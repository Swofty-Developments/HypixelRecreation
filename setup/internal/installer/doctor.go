package installer

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"sort"
	"strconv"
	"strings"
	"time"
)

var ErrDoctorFindings = errors.New("doctor found problems; review the diagnostic report")

type doctorReport struct {
	text               strings.Builder
	secrets            []string
	problems, warnings int
}

func (r *doctorReport) add(level, format string, args ...any) {
	if level == "FAIL" {
		r.problems++
	}
	if level == "WARN" {
		r.warnings++
	}
	fmt.Fprintf(&r.text, "[%s] %s\n", level, fmt.Sprintf(format, args...))
}

func RunDoctor(ctx context.Context, dir string, out io.Writer) (result error) {
	ctx, cancel := context.WithTimeout(ctx, 3*time.Minute)
	defer cancel()
	r := &doctorReport{}
	defer func() {
		r.add("INFO", "Summary: %d problem(s), %d warning(s). Skipped checks are not evidence of readiness.", r.problems, r.warnings)
		report := doctorRedact(r.text.String(), r.secrets)
		if _, err := io.WriteString(out, report); err != nil {
			result = fmt.Errorf("write diagnostic report: %w", err)
		} else if r.problems > 0 {
			result = ErrDoctorFindings
		}
	}()
	r.add("INFO", "Hypixel startup diagnostic report — %s", time.Now().UTC().Format(time.RFC3339))
	r.add("INFO", "Read-only: no installs, image pulls/builds, container starts/restarts, configuration changes, or volume changes.")
	r.add("INFO", "Known secrets and common credential formats are redacted. Review player data, hostnames and custom log content before sharing.")
	r.add("INFO", "Installer client: %s/%s; distribution: %s", runtime.GOOS, runtime.GOARCH, DetectPlatform().Label())
	for _, entry := range os.Environ() {
		if key, value, ok := strings.Cut(entry, "="); ok {
			doctorCollectSecrets(map[string]string{key: value}, &r.secrets)
		}
	}
	for _, path := range []string{".env", "configuration/forwarding.secret", "configuration/config.yml", "configuration/config.docker.yml", "configuration/velocity.toml", "configuration/server.toml"} {
		if data, err := os.ReadFile(filepath.Join(dir, path)); err == nil {
			if strings.HasSuffix(path, "forwarding.secret") {
				r.secrets = append(r.secrets, strings.TrimSpace(string(data)))
			} else {
				doctorCollectSecrets(doctorFileValues(string(data)), &r.secrets)
			}
		}
	}
	dependencies := CheckDependenciesReport(ctx)
	if dependencies.OK() {
		r.add("PASS", "Installer dependencies are available")
	} else {
		for _, dep := range dependencies.Missing {
			r.add("FAIL", "Dependency %s: %s", dep.Name, dep.Detail)
		}
		r.add("INFO", "Dependency installation instructions (not executed):\n%s", dependencies.Instructions())
	}
	for _, command := range [][]string{{"--version"}, {"compose", "version", "--short"}, {"buildx", "version"}} {
		if data, err := dockerOutput(ctx, "", command...); err == nil {
			r.add("INFO", "%s", strings.TrimSpace(string(data)))
		}
	}
	data, err := dockerOutput(ctx, "", "info", "--format", "{{json .}}")
	if err != nil {
		r.add("FAIL", "Docker daemon unavailable: %v", err)
		return nil
	}
	var info struct {
		OSType, Architecture, KernelVersion, DockerRootDir, ServerVersion string
		MemTotal                                                          uint64
		NCPU                                                              int
	}
	if err := json.Unmarshal(data, &info); err != nil {
		r.add("FAIL", "Cannot parse Docker daemon information: %v", err)
		return nil
	}
	arch := normalizeArchitecture(info.Architecture)
	r.add("INFO", "Docker Engine %s: %s/%s, kernel %s, %d CPUs, %d MiB RAM capacity", info.ServerVersion, info.OSType, arch, info.KernelVersion, info.NCPU, info.MemTotal/(1024*1024))
	if info.OSType != "linux" || (arch != "amd64" && arch != "arm64") {
		r.add("FAIL", "Use Linux containers on native amd64/arm64 for this stack")
	}
	if platform := os.Getenv("DOCKER_DEFAULT_PLATFORM"); platform != "" {
		if err := checkPlatform(platform, arch); err != nil {
			r.add("FAIL", "%v", err)
		} else {
			r.add("PASS", "Default platform matches the daemon")
		}
	}
	project, err := readComposeProject(ctx, dir)
	if err != nil {
		configured := os.Getenv("COMPOSE_FILE") != ""
		for _, name := range []string{"compose.yaml", "compose.yml", "docker-compose.yaml", "docker-compose.yml"} {
			if info, statErr := os.Stat(filepath.Join(dir, name)); statErr == nil && !info.IsDir() {
				configured = true
			}
		}
		if data, readErr := os.ReadFile(filepath.Join(dir, ".env")); readErr == nil && doctorFileValues(string(data))["COMPOSE_FILE"] != "" {
			configured = true
		}
		if configured {
			r.add("FAIL", "Compose configuration could not be resolved: %v", err)
		} else {
			r.add("WARN", "No readable Compose project; host checks only. Use --dir with the directory containing your Compose file: %v", err)
		}
		return nil
	}
	r.add("PASS", "Compose configuration resolved (%d selected services)", len(project.Services))
	servers, services := 0, 0
	for name, service := range project.Services {
		doctorCollectSecrets(service.Environment, &r.secrets)
		if strings.HasPrefix(name, "hypixelcore_") || name == "prototype_lobby" {
			servers++
		}
		if strings.HasPrefix(name, "service_") {
			services++
		}
		if service.Platform != "" {
			if err := checkPlatform(service.Platform, arch); err != nil {
				r.add("FAIL", "%s: %v", name, err)
			}
		}
	}
	estimate := EstimateRAMMB(servers, services)
	if info.MemTotal/(1024*1024) < uint64(estimate.MinimumMB) {
		r.add("FAIL", "Selection RAM estimate: %d MiB minimum, daemon capacity %d MiB; select fewer servers or increase Docker RAM", estimate.MinimumMB, info.MemTotal/(1024*1024))
	} else {
		r.add("INFO", "Selection estimate: %d MiB minimum, %d MiB recommended; not a measurement of free memory", estimate.MinimumMB, estimate.RecommendedMB)
	}
	if _, ok := project.Services["mongodb"]; ok {
		switch checkMongoKernel(info.KernelVersion) {
		case mongoKernelUnsafe:
			r.add("FAIL", "Daemon kernel fails this deployment's MongoDB 8.0.9 compatibility check. Preserve volumes and consult MongoDB production notes; do not downgrade/delete data")
		case mongoKernelWarn:
			r.add("WARN", "Daemon kernel %s is a distribution-packaged kernel in the 6.19-7.0.13 base range; ensure MongoDB 8.0.9 compatibility fixes are backported and verify MongoDB health", info.KernelVersion)
		default:
			r.add("PASS", "Daemon kernel passes the bundled MongoDB kernel check")
		}
	}
	r.checkFiles(dir, project)
	endpoint := os.Getenv("DOCKER_HOST")
	if endpoint == "" || os.Getenv("DOCKER_CONTEXT") != "" {
		if data, err := dockerOutput(ctx, "", "context", "inspect", "--format", "{{.Endpoints.docker.Host}}"); err == nil {
			endpoint = strings.TrimSpace(string(data))
		}
	}
	kernel, _ := os.ReadFile("/proc/sys/kernel/osrelease")
	if runtime.GOOS == "linux" && strings.HasPrefix(endpoint, "unix://") && strings.TrimSpace(string(kernel)) == info.KernelVersion {
		runner := NewRunner(dir)
		err := runner.checkLocalResources(ctx, dir, info.DockerRootDir, project, false, true)
		close(runner.Events)
		for event := range runner.Events {
			r.add("INFO", "%s", event.Line)
		}
		if err != nil {
			r.add("FAIL", "Local resources: %v", err)
		}
		_, usesMongo := project.Services["mongodb"]
		if usesMongo && arch == "amd64" {
			if data, err := os.ReadFile("/proc/cpuinfo"); err != nil {
				r.add("WARN", "Cannot verify AVX support")
			} else if !strings.Contains(" "+strings.Join(strings.Fields(string(data)), " ")+" ", " avx ") {
				r.add("FAIL", "Bundled MongoDB requires AVX support exposed to the daemon")
			} else {
				r.add("PASS", "Local CPU exposes AVX")
			}
		} else if usesMongo {
			r.add("WARN", "ARM MongoDB requires ARMv8.2-A or later; confirm the daemon CPU model")
		}
	} else {
		r.add("WARN", "Remote/Desktop daemon: disk, published ports, and CPU capabilities require verification on the Docker host/VM")
	}
	images := map[string]bool{}
	runtimes := map[string]bool{}
	running := map[string]string{}
	for _, name := range startupOrder(project) {
		if ctx.Err() != nil {
			r.add("FAIL", "Diagnostic deadline/cancellation reached; remaining services skipped")
			break
		}
		if id := r.checkService(ctx, dir, name, project.Services[name], arch, images, runtimes); id != "" {
			running[name] = id
		}
	}
	// The bundled proxy includes netcat; use it to check Docker DNS/network reachability.
	if proxy := running["proxy"]; proxy != "" {
		for _, target := range []struct{ name, port string }{{"mongodb", "27017"}, {"redis", "6379"}} {
			if running[target.name] == "" {
				continue
			}
			if _, err := dockerOutput(ctx, dir, "exec", proxy, "nc", "-z", "-w", "2", target.name, target.port); err != nil {
				r.add("FAIL", "Proxy cannot reach %s on its Compose network: %v", target.name, err)
			} else {
				r.add("PASS", "Proxy can reach %s on its Compose network", target.name)
			}
		}
	} else {
		r.add("SKIP", "Cross-container database reachability: proxy is not running")
	}
	return nil
}

func (r *doctorReport) checkFiles(dir string, project composeProject) {
	path := filepath.Join(dir, "configuration", "config.yml")
	data, err := os.ReadFile(path)
	if os.IsNotExist(err) {
		path = filepath.Join(dir, "configuration", "config.docker.yml")
		data, err = os.ReadFile(path)
	}
	if err != nil {
		r.add("WARN", "No readable host application config; the image may contain a baked-in copy: %v", err)
	} else {
		values := doctorFileValues(string(data))
		for _, key := range []string{"mongodb", "redis-uri", "velocity-secret"} {
			value := values[key]
			if value == "" {
				r.add("FAIL", "Application config is missing %s", key)
				continue
			}
			if key == "velocity-secret" {
				continue
			}
			parsed, err := url.Parse(value)
			if err != nil || parsed.Host == "" {
				r.add("FAIL", "Application config %s has an invalid URI", key)
				continue
			}
			if parsed.Hostname() == "localhost" || parsed.Hostname() == "127.0.0.1" || parsed.Hostname() == "::1" {
				r.add("WARN", "Application config %s points at container loopback; bundled databases normally use the mongodb/redis Compose service name", key)
			}
		}
		r.add("INFO", "Host application config keys checked; YAML syntax and the active in-container copy still depend on application startup")
	}
	needsAssets := false
	for _, service := range project.Services {
		if strings.Contains(service.Environment["SERVICE_CMD"], "HypixelCore.jar") {
			needsAssets = true
		}
	}
	if needsAssets && !LimboAssetsPresent(filepath.Join(dir, "configuration")) {
		r.add("WARN", "World assets are incomplete on the host; check the running game image or import world assets before rebuilding")
	}
}

func (r *doctorReport) checkService(ctx context.Context, dir, name string, service composeService, arch string, images, runtimes map[string]bool) string {
	ids, err := dockerOutput(ctx, dir, "compose", "ps", "--all", "--quiet", name)
	if err != nil {
		r.add("FAIL", "%s: cannot resolve container: %v", name, err)
		return ""
	}
	containers := strings.Fields(string(ids))
	if len(containers) == 0 {
		r.add("WARN", "%s: container not created; no container will be started by doctor", name)
		r.checkCachedImage(ctx, dir, name, service.Image, arch, images)
		return ""
	}
	if len(containers) != 1 {
		r.add("WARN", "%s: %d containers found; inspect each replica manually", name, len(containers))
		return ""
	}
	id := containers[0]
	data, err := dockerOutput(ctx, dir, "inspect", id, "--format", "{{json .}}")
	if err != nil {
		r.add("FAIL", "%s: cannot inspect: %v", name, err)
		return ""
	}
	var container struct {
		startupContainer
		Image  string
		Config struct {
			Image string
			Env   []string
		}
		HostConfig struct {
			Memory        int64
			RestartPolicy struct {
				Name              string
				MaximumRetryCount int
			}
		}
	}
	if err := json.Unmarshal(data, &container); err != nil {
		r.add("FAIL", "%s: invalid container inspection: %v", name, err)
		return ""
	}
	env := map[string]string{}
	for _, entry := range container.Config.Env {
		if key, value, ok := strings.Cut(entry, "="); ok {
			env[key] = value
		}
	}
	doctorCollectSecrets(env, &r.secrets)
	r.add("INFO", "%s: configured-image=%s actual-image=%s digest=%s", name, service.Image, container.Config.Image, container.Image)
	state := container.State
	r.add("INFO", "%s: state=%s exit=%d restarts=%d OOMKilled=%t memory-limit=%d MiB restart-policy=%s:%d", name, state.Status, state.ExitCode, container.RestartCount, state.OOMKilled, container.HostConfig.Memory/(1024*1024), container.HostConfig.RestartPolicy.Name, container.HostConfig.RestartPolicy.MaximumRetryCount)
	if state.Status != "running" {
		r.add("FAIL", "%s is not running; repair the cause, then use checked Start all", name)
	}
	if state.OOMKilled {
		r.add("FAIL", "%s was killed for memory exhaustion", name)
	}
	if container.RestartCount > 0 {
		r.add("WARN", "%s has restarted %d time(s); this counter includes historical restarts", name, container.RestartCount)
	}
	hintName := name
	if name == "mongodb" {
		hintName = "hypixel_mongo"
	}
	for _, hint := range exitHints(hintName, state.ExitCode, state.OOMKilled) {
		r.add("INFO", "%s: %s", name, hint)
	}
	if state.Health != nil {
		level := "PASS"
		if state.Health.Status != "healthy" {
			level = "FAIL"
		}
		r.add(level, "%s health=%s", name, state.Health.Status)
		if len(state.Health.Log) > 0 {
			check := state.Health.Log[len(state.Health.Log)-1]
			r.add("INFO", "%s latest health check: exit=%d %s", name, check.ExitCode, strings.TrimSpace(check.Output))
		}
	}
	image := container.Image
	if image == "" {
		image = container.Config.Image
	}
	r.checkCachedImage(ctx, dir, name, image, arch, images)

	args := []string{"logs", "--tail", "80"}
	if state.StartedAt != "" && !strings.HasPrefix(state.StartedAt, "0001-") {
		args = append(args, "--since", state.StartedAt)
	}
	args = append(args, id)
	if logs, err := dockerOutput(ctx, dir, args...); err != nil {
		r.add("WARN", "%s logs unavailable: %v", name, err)
	} else {
		if err := startupLogError(string(logs)); err != nil {
			r.add("FAIL", "%s: %v", name, err)
		}
		for _, hint := range doctorLogHints(string(logs)) {
			r.add("INFO", "%s: %s", name, hint)
		}
		r.add("INFO", "%s current-run log tail:\n%s", name, strings.TrimSpace(string(logs)))
	}
	if state.Status != "running" {
		r.add("SKIP", "%s JVM/assets/connectivity checks require an already running container", name)
		return ""
	}
	if name == "mongodb" {
		if _, err := dockerOutput(ctx, dir, "exec", id, "mongosh", "--quiet", "--eval", "quit(db.adminCommand('ping').ok === 1 ? 0 : 1)"); err != nil {
			r.add("FAIL", "MongoDB local ping failed (check authentication if configured): %v", err)
		} else {
			r.add("PASS", "MongoDB local ping")
		}
	} else if name == "redis" {
		if data, err := dockerOutput(ctx, dir, "exec", id, "redis-cli", "ping"); err != nil || strings.TrimSpace(string(data)) != "PONG" {
			r.add("FAIL", "Redis local ping failed (check authentication if configured): %s %v", strings.TrimSpace(string(data)), err)
		} else {
			r.add("PASS", "Redis local ping")
		}
	}
	java := name == "proxy" || strings.HasPrefix(strings.TrimSpace(env["SERVICE_CMD"]), "java ") || strings.HasPrefix(strings.TrimSpace(service.Environment["SERVICE_CMD"]), "java ")
	if java && !runtimes[image] {
		runtimes[image] = true
		// Reading release metadata avoids starting a second JVM inside a memory-limited server.
		if data, err := dockerOutput(ctx, dir, "exec", id, "sh", "-ec", `cat "${JAVA_HOME:?}/release"`); err != nil {
			r.add("WARN", "%s Java release metadata unavailable; no additional JVM was launched: %v", name, err)
		} else {
			values := doctorFileValues(string(data))
			version := values["JAVA_VERSION"]
			major, _ := strconv.Atoi(strings.Split(version, ".")[0])
			level := "PASS"
			if major == 0 {
				level = "WARN"
			} else if major < 25 {
				level = "FAIL"
			} else if major != 25 {
				level = "WARN"
			}
			r.add(level, "%s Java=%s architecture=%s (project targets Java 25)", name, version, values["OS_ARCH"])
		}
	}
	if strings.Contains(env["SERVICE_CMD"]+service.Environment["SERVICE_CMD"], "HypixelCore.jar") {
		if _, err := dockerOutput(ctx, dir, "exec", id, "sh", "-ec", `test -s /app/configuration/limbo.schem && ls /app/configuration/world/*.polar >/dev/null 2>&1`); err != nil {
			r.add("FAIL", "%s game-world assets unavailable in the running container: %v", name, err)
		} else {
			r.add("PASS", "%s game-world assets exist in the running container", name)
		}
	}
	return id
}

func (r *doctorReport) checkCachedImage(ctx context.Context, dir, name, image, arch string, images map[string]bool) {
	if image == "" || images[image] {
		return
	}
	images[image] = true
	if data, err := dockerOutput(ctx, dir, "image", "inspect", image, "--format", "{{.Os}}/{{.Architecture}}"); err != nil {
		r.add("WARN", "%s: cached image platform unavailable; no image will be pulled: %v", name, err)
	} else if err := checkPlatform(strings.TrimSpace(string(data)), arch); err != nil {
		r.add("FAIL", "%s: %v", name, err)
	} else {
		r.add("PASS", "%s image platform=%s", name, strings.TrimSpace(string(data)))
	}
}

func doctorLogHints(logs string) []string {
	patterns := map[string]string{
		"UnsupportedClassVersionError": "JAR/runtime Java versions differ; rebuild the pinned Java 25 image or select Java 25 for manual deployment.",
		"OutOfMemoryError":             "Java exhausted memory; inspect the per-service container limit and heap/native headroom before increasing budgets.",
		"Unable to access jarfile":     "The application JAR is missing/unreadable; rebuild the relevant image and check the configured command.",
		"Invalid or corrupt jarfile":   "The JAR download/local build is invalid; replace it and rebuild the image.",
		"Connection refused":           "A configured endpoint refused a connection; compare the application config with database health and Docker service DNS.",
		"UnknownHostException":         "A configured hostname did not resolve; verify Compose service names and the shared Docker network.",
		"Authentication failed":        "The database rejected credentials; verify the URI/authentication settings without resetting database data.",
		"Unrecognized VM option":       "A JVM option is unsupported; inspect JDK_JAVA_OPTIONS/JAVA_TOOL_OPTIONS and the image runtime version.",
	}
	filtered := filterJVMOptionBanners(logs)
	hints := []string{}
	for pattern, hint := range patterns {
		if strings.Contains(filtered, pattern) {
			hints = append(hints, hint)
		}
	}
	sort.Strings(hints)
	return hints
}
