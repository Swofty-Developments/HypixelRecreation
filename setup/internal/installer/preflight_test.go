package installer

import (
	"context"
	"strings"
	"testing"
)

func TestMongoKernelCompatibility(t *testing.T) {
	for _, kernel := range []string{"6.8.0-azure", "6.18.9", "7.0.14", "7.1.0", "8.0.0"} {
		if checkMongoKernel(kernel) != mongoKernelOK {
			t.Fatalf("rejected %s", kernel)
		}
	}
	for _, kernel := range []string{"7.0.0-1020-azure", "6.19.0-24-generic"} {
		if checkMongoKernel(kernel) != mongoKernelWarn {
			t.Fatalf("expected warning for distro-packaged kernel %s", kernel)
		}
	}
	for _, kernel := range []string{"6.19.0", "6.20.0", "7.0.0-generic", "7.0.13", "unknown"} {
		if checkMongoKernel(kernel) != mongoKernelUnsafe {
			t.Fatalf("accepted %s", kernel)
		}
	}
}

func TestNativePlatformValidation(t *testing.T) {
	for _, p := range []string{"linux/amd64", "linux/x86_64"} {
		if err := checkPlatform(p, "amd64"); err != nil {
			t.Fatal(err)
		}
	}
	if err := checkPlatform("linux/arm64/v8", "aarch64"); err != nil {
		t.Fatal(err)
	}
	for _, p := range []string{"windows/amd64", "linux/arm64", "linux/amd64/v2", "amd64"} {
		if checkPlatform(p, "amd64") == nil {
			t.Fatalf("accepted %s", p)
		}
	}
}

func TestPreflightStopsBeforeStartingOnIncompatibility(t *testing.T) {
	fakeDocker(t, `case "${1:-} ${2:-}" in
"compose config") printf '%s' '{"services":{"mongodb":{"image":"mongo:8.0.9-noble"}}}' ;;
"info --format") printf '{"OSType":"linux","Architecture":"amd64","KernelVersion":"%s","MemTotal":%s,"NCPU":4}' "${TEST_KERNEL:-6.8.0}" "${TEST_MEMORY:-16777216000}" ;;
"image inspect") printf '%s' 'linux/amd64' ;;
esac
`)
	t.Setenv("DOCKER_HOST", "tcp://test-daemon:2376")
	t.Setenv("DOCKER_CONTEXT", "")
	t.Setenv("DOCKER_DEFAULT_PLATFORM", "")
	t.Setenv("TEST_KERNEL", "6.19.0")
	r := NewRunner("")
	if _, err := r.preflight(context.Background(), "", false, true); err == nil || !strings.Contains(err.Error(), "unsafe") {
		t.Fatalf("got %v", err)
	}
	t.Setenv("TEST_KERNEL", "6.8.0")
	t.Setenv("DOCKER_DEFAULT_PLATFORM", "windows/amd64")
	if _, err := r.preflight(context.Background(), "", false, true); err == nil || !strings.Contains(err.Error(), "override") {
		t.Fatalf("got %v", err)
	}
	t.Setenv("DOCKER_DEFAULT_PLATFORM", "")
	t.Setenv("TEST_MEMORY", "104857600")
	if _, err := r.preflight(context.Background(), "", false, true); err == nil || !strings.Contains(err.Error(), "RAM") {
		t.Fatalf("got %v", err)
	}
	// Building all selections in CI must not require enough RAM to run them all.
	if _, err := r.preflight(context.Background(), "", true, false); err != nil {
		t.Fatal(err)
	}
}

func TestImageManifestMustSupportNativeArchitecture(t *testing.T) {
	fakeDocker(t, `case "${1:-} ${2:-}" in
"image inspect") exit 1 ;;
"buildx imagetools") printf '%s' '{"manifests":[{"platform":{"os":"linux","architecture":"arm64"}}]}' ;;
esac
`)
	if err := checkImagePlatform(context.Background(), "", "test:image", "arm64"); err != nil {
		t.Fatal(err)
	}
	if err := checkImagePlatform(context.Background(), "", "test:image", "amd64"); err == nil {
		t.Fatal("accepted wrong architecture")
	}
}

func TestSingleArchImageManifestValidation(t *testing.T) {
	fakeDocker(t, `case "${1:-} ${2:-} ${4:-}" in
"image inspect "*) exit 1 ;;
"buildx imagetools --raw") printf '%s' '{"schemaVersion":2,"config":{"digest":"sha256:abc"}}' ;;
"buildx imagetools --format") printf '%s' 'linux/amd64' ;;
esac
`)
	if err := checkImagePlatform(context.Background(), "", "test:single", "amd64"); err != nil {
		t.Fatal(err)
	}
	if err := checkImagePlatform(context.Background(), "", "test:single", "arm64"); err == nil {
		t.Fatal("accepted wrong single-arch platform")
	}
}

func TestMongoKernelPreflightWarningsAndStartupRestrictions(t *testing.T) {
	for _, tt := range []struct {
		name, kernel, warning string
		starting, wantError   bool
	}{
		{"compatible startup", "6.8.0", "", true, false},
		{"distribution startup", "7.0.0-1020-azure", "distribution-packaged kernel", true, false},
		{"distribution build", "7.0.0-1020-azure", "distribution-packaged kernel", false, false},
		{"unsafe startup", "7.0.13", "", true, true},
		{"unsafe build", "7.0.13", "continuing build-only install", false, false},
		{"unrecognized startup", "unknown", "", true, true},
		{"unrecognized build", "unknown", "continuing build-only install", false, false},
	} {
		t.Run(tt.name, func(t *testing.T) {
			fakeDocker(t, `case "${1:-} ${2:-}" in
"compose version"|"buildx version"|"info ") ;;
"compose config") printf '%s' '{"services":{"mongodb":{"image":"mongo:8.0.9-noble"}}}' ;;
"info --format") printf '{"OSType":"linux","Architecture":"amd64","KernelVersion":"%s","MemTotal":16777216000,"NCPU":4}' "$TEST_KERNEL" ;;
"image inspect") printf '%s' 'linux/amd64' ;;
*) echo "unexpected Docker command: $*" >&2; exit 99 ;;
esac
`)
			t.Setenv("TEST_KERNEL", tt.kernel)
			t.Setenv("DOCKER_HOST", "tcp://test-daemon:2376")
			t.Setenv("DOCKER_CONTEXT", "")
			t.Setenv("DOCKER_DEFAULT_PLATFORM", "")
			r := NewRunner("")
			_, err := r.preflight(context.Background(), "", !tt.starting, tt.starting)
			if tt.wantError {
				if err == nil || !strings.Contains(err.Error(), "MongoDB 8.0.9 kernel compatibility check failed") {
					t.Fatalf("expected MongoDB kernel rejection, got %v", err)
				}
			} else if err != nil {
				t.Fatal(err)
			}
			close(r.Events)
			var warnings []string
			for event := range r.Events {
				if strings.HasPrefix(event.Line, "Warning:") {
					warnings = append(warnings, event.Line)
				}
			}
			if tt.warning == "" {
				if len(warnings) != 0 {
					t.Fatalf("unexpected warnings: %v", warnings)
				}
			} else if len(warnings) != 1 || !strings.Contains(warnings[0], tt.warning) || !strings.Contains(warnings[0], tt.kernel) {
				t.Fatalf("expected warning %q for %s, got %v", tt.warning, tt.kernel, warnings)
			}
		})
	}
}

func TestRedisOnlyStartupDoesNotApplyMongoKernelRestrictions(t *testing.T) {
	fakeDocker(t, `case "${1:-} ${2:-}" in
"compose config") printf '%s' '{"services":{"redis":{"image":"redis:test"}}}' ;;
"info --format") printf '%s' '{"OSType":"linux","Architecture":"amd64","KernelVersion":"6.19.0","MemTotal":16777216000,"NCPU":4}' ;;
"image inspect") printf '%s' 'linux/amd64' ;;
esac
`)
	t.Setenv("DOCKER_HOST", "tcp://test-daemon:2376")
	t.Setenv("DOCKER_CONTEXT", "")
	t.Setenv("DOCKER_DEFAULT_PLATFORM", "")
	if _, err := NewRunner("").preflight(context.Background(), "", false, true); err != nil {
		t.Fatal(err)
	}
}
