package installer

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"sort"
	"strconv"
	"strings"
	"time"
)

type composeProject struct {
	Services map[string]composeService `json:"services"`
}

type composeService struct {
	Image         string            `json:"image"`
	Environment   map[string]string `json:"environment"`
	Platform      string            `json:"platform"`
	ContainerName string            `json:"container_name"`
	Restart       string            `json:"restart"`
	Build         *struct {
		Dockerfile string `json:"dockerfile"`
	} `json:"build"`
	Ports []struct {
		HostIP    string `json:"host_ip"`
		Published string `json:"published"`
		Protocol  string `json:"protocol"`
	} `json:"ports"`
}

func dockerOutput(ctx context.Context, dir string, args ...string) ([]byte, error) {
	timeout, cancel := context.WithTimeout(ctx, 45*time.Second)
	defer cancel()
	cmd := exec.CommandContext(timeout, "docker", args...)
	cmd.Dir = dir
	out, err := cmd.CombinedOutput()
	if err != nil {
		return nil, fmt.Errorf("docker %s: %w: %s", strings.Join(args, " "), err, strings.TrimSpace(string(out)))
	}
	return out, nil
}

func readComposeProject(ctx context.Context, dir string) (composeProject, error) {
	out, err := dockerOutput(ctx, dir, "compose", "config", "--format", "json")
	if err != nil {
		return composeProject{}, err
	}
	var project composeProject
	if err := json.Unmarshal(out, &project); err != nil {
		return project, err
	}
	if len(project.Services) == 0 {
		return project, fmt.Errorf("Compose contains no services")
	}
	return project, nil
}

func normalizeArchitecture(arch string) string {
	switch arch {
	case "x86_64":
		return "amd64"
	case "aarch64":
		return "arm64"
	}
	return arch
}

func checkPlatform(platform, arch string) error {
	parts := strings.Split(platform, "/")
	if len(parts) < 2 || parts[0] != "linux" || normalizeArchitecture(parts[1]) != normalizeArchitecture(arch) {
		return fmt.Errorf("platform %q does not match Docker's native linux/%s platform; remove the platform override or use a native Docker daemon", platform, arch)
	}
	if len(parts) > 3 || len(parts) == 3 && (parts[1] != "arm64" || parts[2] != "v8") {
		return fmt.Errorf("unsupported platform variant %q", platform)
	}
	return nil
}

type mongoKernelCheck int

const (
	mongoKernelOK mongoKernelCheck = iota
	mongoKernelWarn
	mongoKernelUnsafe
)

func checkMongoKernel(kernel string) mongoKernelCheck {
	var major, minor, patch int
	n, err := fmt.Sscanf(kernel, "%d.%d.%d", &major, &minor, &patch)
	if err != nil || n < 3 {
		return mongoKernelUnsafe
	}
	if major < 6 || (major == 6 && minor < 19) || (major == 7 && (minor > 0 || patch >= 14)) || major > 7 {
		return mongoKernelOK
	}
	// Distribution kernels (e.g. Ubuntu/Azure "7.0.0-1020-azure") keep the base
	// upstream version and carry backported fixes in their numeric ABI suffix.
	prefix := fmt.Sprintf("%d.%d.%d-", major, minor, patch)
	if rest, ok := strings.CutPrefix(kernel, prefix); ok && len(rest) > 0 && rest[0] >= '0' && rest[0] <= '9' {
		return mongoKernelWarn
	}
	return mongoKernelUnsafe
}

func mongoKernelCompatible(kernel string) bool {
	return checkMongoKernel(kernel) == mongoKernelOK
}

func (r *Runner) preflight(ctx context.Context, dir string, building, starting bool) (composeProject, error) {
	if err := CheckDependencies(ctx); err != nil {
		return composeProject{}, err
	}
	project, err := readComposeProject(ctx, dir)
	if err != nil {
		return project, err
	}
	out, err := dockerOutput(ctx, dir, "info", "--format", "{{json .}}")
	if err != nil {
		return project, err
	}
	var info struct {
		OSType, Architecture, KernelVersion, DockerRootDir string
		MemTotal                                           uint64
		NCPU                                               int
	}
	if err := json.Unmarshal(out, &info); err != nil {
		return project, err
	}
	arch := normalizeArchitecture(info.Architecture)
	r.emit("Docker daemon: %s/%s, kernel %s, %d CPUs, %d MiB RAM", info.OSType, arch, info.KernelVersion, info.NCPU, info.MemTotal/(1024*1024))
	if info.OSType != "linux" || (arch != "amd64" && arch != "arm64") {
		return project, fmt.Errorf("this stack requires native Linux containers on amd64 or arm64; switch Docker Desktop to Linux containers")
	}
	if platform := os.Getenv("DOCKER_DEFAULT_PLATFORM"); platform != "" {
		if err := checkPlatform(platform, arch); err != nil {
			return project, err
		}
	}
	servers, services := 0, 0
	for name, service := range project.Services {
		if strings.HasPrefix(name, "hypixelcore_") || name == "prototype_lobby" {
			servers++
		}
		if strings.HasPrefix(name, "service_") {
			services++
		}
		if service.Platform != "" {
			if err := checkPlatform(service.Platform, arch); err != nil {
				return project, err
			}
		}
	}
	estimate := EstimateRAMMB(servers, services)
	if starting && info.MemTotal/(1024*1024) < uint64(estimate.MinimumMB) {
		return project, fmt.Errorf("Docker has %d MiB RAM, below the %d MiB minimum estimate for this selection; select fewer servers or allocate more memory to Docker", info.MemTotal/(1024*1024), estimate.MinimumMB)
	}
	if info.MemTotal/(1024*1024) < uint64(estimate.RecommendedMB) {
		r.emit("Warning: recommended Docker RAM for this selection is %d MiB", estimate.RecommendedMB)
	}

	// Check the daemon's kernel only when the bundled database is selected.
	_, usesMongo := project.Services["mongodb"]
	if usesMongo {
		switch checkMongoKernel(info.KernelVersion) {
		case mongoKernelUnsafe:
			if starting {
				return project, fmt.Errorf("MongoDB 8.0.9 kernel compatibility check failed for Docker kernel %s (unsafe range: 6.19 through 7.0.13; unrecognized versions require manual verification). Use a compatible daemon kernel before starting. Existing database volumes have not been changed", info.KernelVersion)
			}
			r.emit("Warning: Docker kernel %s fails the MongoDB 8.0.9 compatibility check (unsafe range: 6.19 through 7.0.13); continuing build-only install without starting containers", info.KernelVersion)
		case mongoKernelWarn:
			r.emit("Warning: Docker kernel %s is a distribution-packaged kernel in the 6.19-7.0.13 base range; ensure MongoDB 8.0.9 compatibility fixes are backported (startup will be verified)", info.KernelVersion)
		}
	}
	endpoint := os.Getenv("DOCKER_HOST")
	if endpoint == "" || os.Getenv("DOCKER_CONTEXT") != "" {
		if data, err := dockerOutput(ctx, dir, "context", "inspect", "--format", "{{.Endpoints.docker.Host}}"); err == nil {
			endpoint = strings.TrimSpace(string(data))
		}
	}
	localKernel, _ := os.ReadFile("/proc/sys/kernel/osrelease")
	local := runtime.GOOS == "linux" && strings.HasPrefix(endpoint, "unix://") && strings.TrimSpace(string(localKernel)) == info.KernelVersion
	if usesMongo && local && arch == "amd64" {
		if data, err := os.ReadFile("/proc/cpuinfo"); err == nil && !strings.Contains(" "+strings.Join(strings.Fields(string(data)), " ")+" ", " avx ") {
			return project, fmt.Errorf("MongoDB 8 requires an AVX-capable CPU exposed to Docker; enable AVX passthrough in the VM or use a compatible host")
		}
	} else if usesMongo {
		r.emit("MongoDB CPU requirements: AVX on amd64; ARMv8.2-A or later on arm64. CPU features cannot be established from this Docker client; database startup will be checked.")
	}

	if local {
		if err := r.checkLocalResources(ctx, dir, info.DockerRootDir, project, building, starting); err != nil {
			return project, err
		}
	} else {
		r.emit("Remote/Desktop Docker: verify free disk space and published ports in the Docker host/VM; client-side checks cannot establish them.")
	}

	images := map[string]bool{}
	for _, service := range project.Services {
		if service.Build == nil {
			images[service.Image] = true
			continue
		}
		if !building {
			if service.Image != "" {
				out, err := dockerOutput(ctx, dir, "image", "inspect", service.Image, "--format", "{{.Os}}/{{.Architecture}}")
				if err != nil {
					return project, fmt.Errorf("local image %s is missing; build proxy and pack_server first: %w", service.Image, err)
				}
				if err := checkPlatform(strings.TrimSpace(string(out)), arch); err != nil {
					return project, err
				}
			}
			continue
		}
		data, err := os.ReadFile(filepath.Join(dir, service.Build.Dockerfile))
		if err != nil {
			return project, err
		}
		for _, line := range strings.Split(string(data), "\n") {
			fields := strings.Fields(line)
			if len(fields) >= 2 && strings.EqualFold(fields[0], "FROM") {
				images[fields[1]] = true
			}
		}
	}
	names := make([]string, 0, len(images))
	for name := range images {
		names = append(names, name)
	}
	sort.Strings(names)
	for _, image := range names {
		r.emit("Checking image platform: %s", image)
		if err := checkImagePlatform(ctx, dir, image, arch); err != nil {
			return project, err
		}
	}
	return project, nil
}

func (r *Runner) checkLocalResources(ctx context.Context, dir, dockerRoot string, project composeProject, building, starting bool) error {
	out, err := dockerOutput(ctx, dir, "ps", "--format", "{{.Names}}")
	if err != nil {
		return err
	}
	running := map[string]bool{}
	for _, name := range strings.Fields(string(out)) {
		running[name] = true
	}
	for name, service := range project.Services {
		if !starting || running[service.ContainerName] {
			continue
		}
		for _, port := range service.Ports {
			if port.Protocol != "tcp" {
				continue
			}
			listener, err := net.Listen("tcp", net.JoinHostPort(port.HostIP, port.Published))
			if err != nil {
				return fmt.Errorf("published port %s for %s is unavailable: %w", port.Published, name, err)
			}
			listener.Close()
		}
	}
	// df is available on both supported installer hosts; avoid platform-specific syscalls.
	paths := []string{dir}
	if dockerRoot != "" && dockerRoot != dir {
		if _, err := os.Stat(dockerRoot); err == nil {
			paths = append(paths, dockerRoot)
		} else {
			r.emit("Cannot inspect Docker storage at %s; verify free disk space on the daemon separately", dockerRoot)
		}
	}
	for _, path := range paths {
		cmd := exec.CommandContext(ctx, "df", "-Pk", path)
		if out, err := cmd.Output(); err == nil {
			lines := strings.Split(strings.TrimSpace(string(out)), "\n")
			fields := strings.Fields(lines[len(lines)-1])
			if len(fields) >= 4 {
				available, err := strconv.ParseUint(fields[3], 10, 64)
				if err == nil {
					r.emit("Filesystem %s: %d MiB available", path, available/1024)
					minimum := uint64(1024 * 1024)
					if building {
						minimum = 5 * 1024 * 1024
					}
					if available < minimum {
						return fmt.Errorf("less than %d GiB free at %s; free disk space before proceeding", minimum/(1024*1024), path)
					}
				}
			}
		} else {
			r.emit("Could not check free disk space at %s: %v", path, err)
		}
	}
	return nil
}

func checkImagePlatform(ctx context.Context, dir, image, arch string) error {
	if out, err := dockerOutput(ctx, dir, "image", "inspect", image, "--format", "{{.Os}}/{{.Architecture}}"); err == nil {
		return checkPlatform(strings.TrimSpace(string(out)), arch)
	}
	out, err := dockerOutput(ctx, dir, "buildx", "imagetools", "inspect", "--raw", image)
	if err != nil {
		return fmt.Errorf("cannot verify image %s: %w", image, err)
	}
	var manifest struct {
		Manifests []struct {
			Platform struct{ OS, Architecture string }
		}
		Config *struct {
			Digest string `json:"digest"`
		} `json:"config"`
	}
	if err := json.Unmarshal(out, &manifest); err != nil {
		return err
	}
	for _, entry := range manifest.Manifests {
		if entry.Platform.OS == "linux" && normalizeArchitecture(entry.Platform.Architecture) == arch {
			return nil
		}
	}
	if len(manifest.Manifests) == 0 && manifest.Config != nil && manifest.Config.Digest != "" {
		if plat, err := dockerOutput(ctx, dir, "buildx", "imagetools", "inspect", "--format", "{{.Image.OS}}/{{.Image.Architecture}}", image); err == nil {
			return checkPlatform(strings.TrimSpace(string(plat)), arch)
		}
	}
	return fmt.Errorf("image %s has no verifiable linux/%s manifest; choose a supported native image", image, arch)
}
