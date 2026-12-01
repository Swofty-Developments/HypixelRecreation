package installer

import (
	"bufio"
	"context"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

type Event struct {
	Line string
	Err  error
	Done bool
}

type Runner struct {
	WorkDir string
	Events  chan Event
}

func NewRunner(workDir string) *Runner {
	return &Runner{WorkDir: workDir, Events: make(chan Event, 256)}
}

func (r *Runner) emit(format string, args ...any) {
	r.Events <- Event{Line: fmt.Sprintf(format, args...)}
}

func (r *Runner) fail(err error) error {
	r.Events <- Event{Err: err, Done: true}
	return err
}

func (r *Runner) done() {
	r.Events <- Event{Done: true}
}

func (r *Runner) Install(ctx context.Context, cfg Config, sourceConfigDir string) {
	defer close(r.Events)
	if err := r.install(ctx, cfg, sourceConfigDir); err != nil {
		r.fail(err)
		return
	}
	r.done()
}

func (r *Runner) install(ctx context.Context, cfg Config, sourceConfigDir string) error {
	if cfg.Reinstall {
		r.emit("Removing previous installation at %s", cfg.InstallDir)
		_ = Compose(ctx, cfg.InstallDir, r.Events, "down", "--rmi", "all", "--volumes")
		if err := os.RemoveAll(cfg.InstallDir); err != nil {
			return err
		}
	}

	r.emit("Creating installation directory")
	if err := os.MkdirAll(cfg.InstallDir, 0o755); err != nil {
		return err
	}

	repoDir, err := r.cloneAssets(ctx, cfg)
	if err != nil {
		return err
	}

	r.emit("Copying configuration files")
	if err := CopyDir(filepath.Join(repoDir, "configuration"), filepath.Join(cfg.InstallDir, "configuration")); err != nil {
		return err
	}
	r.emit("Copying Dockerfiles")
	if err := CopyDir(filepath.Join(repoDir, "DockerFiles"), filepath.Join(cfg.InstallDir, "DockerFiles")); err != nil {
		return err
	}
	if sourceConfigDir != "" {
		if _, err := os.Stat(sourceConfigDir); err == nil {
			if err := CopyDir(sourceConfigDir, filepath.Join(cfg.InstallDir, "configuration")); err != nil {
				return err
			}
		}
	}

	r.emit("Writing generated Compose and application config")
	if err := PrepareFiles(cfg); err != nil {
		return err
	}
	if _, err := r.preflight(ctx, cfg.InstallDir, true, !cfg.NoStart); err != nil {
		return err
	}
	r.emit("Checking for world assets")
	if err := DownloadLimboAssets(ctx, cfg.InstallDir, r.Events); err != nil {
		return fmt.Errorf("world assets are required: %w; %s", err, LimboAssetsManualHint())
	}
	r.emit("Building proxy and shared runtime images")
	if err := Compose(ctx, cfg.InstallDir, r.Events, "build", "--pull", "proxy", "pack_server"); err != nil {
		return err
	}

	if cfg.NoStart {
		r.emit("Skipping container start")
		return nil
	}

	return r.Start(ctx, cfg.InstallDir)
}

func (r *Runner) cloneAssets(ctx context.Context, cfg Config) (string, error) {
	if cfg.SourceRepo != "" {
		r.emit("Using repository assets from %s", cfg.SourceRepo)
		return cfg.SourceRepo, nil
	}

	installDir := cfg.InstallDir
	repoDir := filepath.Join(installDir, "_repo")
	if _, err := os.Stat(filepath.Join(repoDir, ".git")); err == nil {
		r.emit("Updating sparse checkout")
		if err := runStream(ctx, repoDir, r.Events, "git", "pull", "--depth", "1"); err != nil {
			return "", err
		}
		if err := runStream(ctx, repoDir, r.Events, "git", "sparse-checkout", "set", "configuration", "DockerFiles"); err != nil {
			return "", err
		}
		return repoDir, nil
	}

	r.emit("Cloning repository assets")
	if err := runStream(ctx, installDir, r.Events, "git", "clone", "--depth", "1", "--filter=blob:none", "--sparse", "https://github.com/"+GitHubRepo+".git", "_repo"); err != nil {
		return "", err
	}
	if err := runStream(ctx, repoDir, r.Events, "git", "sparse-checkout", "set", "configuration", "DockerFiles"); err != nil {
		return "", err
	}
	return repoDir, nil
}

func (r *Runner) Start(ctx context.Context, dir string) error {
	project, err := r.preflight(ctx, dir, false, true)
	if err != nil {
		return err
	}
	return r.startProject(ctx, dir, project)
}

func (r *Runner) dependencyFailure(ctx context.Context, dir, label, container string, cause error) error {
	r.emit("%s did not start: %v", label, cause)
	r.emit("Automatic restarts remain disabled for services checked in this startup attempt; fix the error and use Start all again.")
	var hints []string
	if state, err := inspectStartupContainer(ctx, dir, container); err == nil {
		r.emit("Container state: %s, exit code %d, restarts %d, OOMKilled=%t", state.State.Status, state.State.ExitCode, state.RestartCount, state.State.OOMKilled)
		hints = exitHints(container, state.State.ExitCode, state.State.OOMKilled)
		if state.State.Status == "running" || state.State.Status == "restarting" {
			stopCtx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
			if err := runStream(stopCtx, dir, r.Events, "docker", "stop", "--time", "10", container); err != nil {
				r.emit("Could not stop failed container: %v", err)
			}
			cancel()
		}
		if state.State.Health != nil && len(state.State.Health.Log) > 0 {
			check := state.State.Health.Log[len(state.State.Health.Log)-1]
			r.emit("Last health check exit %d: %s", check.ExitCode, strings.TrimSpace(check.Output))
		}
	} else {
		r.emit("Could not inspect %s: %v", container, err)
	}
	r.emit("Last %s log lines:", label)
	if err := runStream(ctx, dir, r.Events, "docker", "logs", "--tail", "40", container); err != nil {
		r.emit("Could not read the %s log: %v", label, err)
	}
	for _, hint := range hints {
		r.emit("%s", hint)
	}
	return fmt.Errorf("%s did not start: %w (see container logs above)", label, cause)
}

func (r *Runner) Reconfigure(ctx context.Context, cfg Config) error {
	repoDir, err := r.cloneAssets(ctx, cfg)
	if err != nil {
		return err
	}
	r.emit("Refreshing Dockerfiles")
	if err := CopyDir(filepath.Join(repoDir, "DockerFiles"), filepath.Join(cfg.InstallDir, "DockerFiles")); err != nil {
		return err
	}

	for _, script := range []string{"entrypoint.sh", "proxy-entrypoint.sh"} {
		if err := copyFile(filepath.Join(repoDir, "configuration", script), filepath.Join(cfg.InstallDir, "configuration", script), 0o644); err != nil {
			return err
		}
	}
	r.emit("Writing updated configuration")
	if err := PrepareFiles(cfg); err != nil {
		return err
	}
	project, err := r.preflight(ctx, cfg.InstallDir, true, !cfg.NoStart)
	if err != nil {
		return err
	}
	if err := DownloadLimboAssets(ctx, cfg.InstallDir, r.Events); err != nil {
		return err
	}
	if err := Compose(ctx, cfg.InstallDir, r.Events, "build", "--pull", "--no-cache", "proxy", "pack_server"); err != nil {
		return err
	}
	if cfg.NoStart {
		r.emit("Skipping container start")
		return nil
	}
	return r.startProject(ctx, cfg.InstallDir, project)
}

func Compose(ctx context.Context, dir string, events chan<- Event, args ...string) error {
	return runStream(ctx, dir, events, "docker", append([]string{"compose"}, args...)...)
}

func runStream(ctx context.Context, dir string, events chan<- Event, name string, args ...string) error {
	cmd := exec.CommandContext(ctx, name, args...)
	cmd.Dir = dir
	cmd.Env = append(os.Environ(), "DOCKER_BUILDKIT=1")

	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	stderr, err := cmd.StderrPipe()
	if err != nil {
		return err
	}
	if err := cmd.Start(); err != nil {
		return err
	}

	done := make(chan struct{}, 2)
	scan := func(r io.Reader) {
		defer func() { done <- struct{}{} }()
		s := bufio.NewScanner(r)
		for s.Scan() {
			events <- Event{Line: s.Text()}
		}
	}
	go scan(stdout)
	go scan(stderr)
	<-done
	<-done

	if err := cmd.Wait(); err != nil {
		return fmt.Errorf("%s %s failed: %w", name, strings.Join(args, " "), err)
	}
	return nil
}

func CheckDependencies(ctx context.Context) error {
	report := CheckDependenciesReport(ctx)
	if report.OK() {
		return nil
	}
	names := make([]string, 0, len(report.Missing))
	for _, dep := range report.Missing {
		names = append(names, dep.Name)
	}
	return fmt.Errorf("missing dependencies: %s\n%s", strings.Join(names, ", "), report.Instructions())
}
