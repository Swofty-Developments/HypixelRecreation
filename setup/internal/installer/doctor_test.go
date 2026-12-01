package installer

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func doctorFixture(t *testing.T) (string, string) {
	t.Helper()
	dir := t.TempDir()
	fixtures := t.TempDir()
	commands := filepath.Join(fixtures, "commands")
	t.Setenv("DOCTOR_FIXTURES", fixtures)
	t.Setenv("DOCTOR_COMMANDS", commands)
	t.Setenv("DOCTOR_HOST_SECRET", "host-secret-value")
	t.Setenv("DOCKER_HOST", "tcp://diagnostic-daemon.invalid:2376")
	t.Setenv("DOCKER_CONTEXT", "")
	t.Setenv("DOCKER_DEFAULT_PLATFORM", "")
	fakeDocker(t, `printf '%s\n' "$*" >> "$DOCTOR_COMMANDS"
case "${1:-} ${2:-}" in
"--version "|"compose version"|"buildx version") echo 'Docker test version' ;;
"info "|"info --format") printf '%s' '{"OSType":"linux","Architecture":"amd64","KernelVersion":"6.8.0","MemTotal":16777216000,"NCPU":4,"ServerVersion":"test"}' ;;
"compose config") cat "$DOCTOR_FIXTURES/compose" ;;
"compose ps") if [ ! -f "$DOCTOR_FIXTURES/no-containers" ]; then printf 'id-%s\n' "$5"; fi ;;
"inspect "*) cat "$DOCTOR_FIXTURES/container-$2" ;;
"image inspect") printf '%s' 'linux/amd64' ;;
"logs "*) for arg do last="$arg"; done; cat "$DOCTOR_FIXTURES/log-$last" ;;
"exec "*)
 case "${3:-}" in
 redis-cli) echo PONG ;;
 mongosh|nc) exit 0 ;;
 sh) printf 'JAVA_VERSION="%s"\nOS_ARCH="x86_64"\n' "${DOCTOR_JAVA_VERSION:-25.0.2}" ;;
 *) echo 'unexpected exec command' >&2; exit 99 ;;
 esac ;;
*) echo 'unexpected/mutating command' >&2; exit 98 ;;
esac
`)
	write := func(name, contents string) {
		t.Helper()
		if err := os.WriteFile(filepath.Join(fixtures, name), []byte(contents), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	write("compose", `{"services":{"mongodb":{"image":"mongo:test"},"redis":{"image":"redis:test"},"proxy":{"environment":{"FORWARDING_SECRET":"compose secret"}},"hypixelcore_hub":{"environment":{"SERVICE_CMD":"java -jar HypixelCore.jar SKYBLOCK_HUB"}}}}`)
	for _, service := range []string{"mongodb", "redis", "proxy", "hypixelcore_hub"} {
		write("container-id-"+service, `{"Image":"shared-image","State":{"Status":"running","StartedAt":"2026-12-01T00:00:00Z","Health":{"Status":"healthy","Log":[{"ExitCode":0,"Output":"password=health-secret"}]}},"Config":{"Image":"app:test","Env":["FORWARDING_SECRET=container secret","SERVICE_CMD=java -jar ServiceParty.jar"]},"HostConfig":{"Memory":1073741824,"RestartPolicy":{"Name":"on-failure","MaximumRetryCount":3}}}`)
		write("log-id-"+service, "Loaded plugin skyblock\ncontainer secret\ncompose secret\nhost-secret-value\nforward secret\napplication YAML secret\n")
	}
	if err := os.MkdirAll(filepath.Join(dir, "configuration"), 0o755); err != nil {
		t.Fatal(err)
	}
	os.WriteFile(filepath.Join(dir, ".env"), []byte("FORWARDING_SECRET='forward secret'\n"), 0o600)
	os.WriteFile(filepath.Join(dir, "configuration", "config.yml"), []byte("mongodb: mongodb://mongodb\nredis-uri: redis://redis:6379\nvelocity-secret: 'application YAML secret'\n"), 0o600)
	return dir, fixtures
}

func TestDoctorIsReadOnlyAndRedactsEveryOutputSource(t *testing.T) {
	dir, fixtures := doctorFixture(t)
	var out bytes.Buffer
	if err := RunDoctor(context.Background(), dir, &out); err != nil {
		t.Fatalf("%v\n%s", err, out.String())
	}
	report := out.String()
	for _, secret := range []string{"container secret", "compose secret", "host-secret-value", "forward secret", "application YAML secret", "health-secret"} {
		if strings.Contains(report, secret) {
			t.Fatalf("secret in report: %s", secret)
		}
	}
	for _, expected := range []string{"Read-only:", "Java=25.0.2", "MongoDB local ping", "Redis local ping", "Proxy can reach mongodb", "[REDACTED]", "0 problem(s)"} {
		if !strings.Contains(report, expected) {
			t.Fatalf("missing %q:\n%s", expected, report)
		}
	}
	data, _ := os.ReadFile(filepath.Join(fixtures, "commands"))
	for _, line := range strings.Split(strings.TrimSpace(string(data)), "\n") {
		fields := strings.Fields(line)
		switch fields[0] {
		case "--version", "info", "inspect", "logs":
		case "compose":
			if fields[1] != "config" && fields[1] != "version" && fields[1] != "ps" {
				t.Fatal(line)
			}
		case "buildx":
			if fields[1] != "version" {
				t.Fatal(line)
			}
		case "image":
			if fields[1] != "inspect" {
				t.Fatal(line)
			}
		case "exec":
			allowed := false
			for _, suffix := range []string{
				"redis-cli ping",
				"mongosh --quiet --eval quit(db.adminCommand('ping').ok === 1 ? 0 : 1)",
				`sh -ec cat "${JAVA_HOME:?}/release"`,
				"sh -ec test -s /app/configuration/limbo.schem && ls /app/configuration/world/*.polar >/dev/null 2>&1",
				"nc -z -w 2 mongodb 27017",
				"nc -z -w 2 redis 6379",
			} {
				if strings.HasSuffix(line, suffix) {
					allowed = true
					break
				}
			}
			if !allowed {
				t.Fatal("doctor executed an unapproved runtime command: " + line)
			}
		default:
			t.Fatal("unexpected Docker command: " + line)
		}
	}
	data, _ = os.ReadFile(filepath.Join(dir, ".env"))
	if string(data) != "FORWARDING_SECRET='forward secret'\n" {
		t.Fatal("doctor changed configuration")
	}
}

func TestDoctorReportsStoppedContainerWithoutExecutingInsideIt(t *testing.T) {
	dir, fixtures := doctorFixture(t)
	data := []byte(`{"State":{"Status":"exited","ExitCode":62,"StartedAt":"2026-12-01T00:00:00Z"},"Config":{}}`)
	if err := os.WriteFile(filepath.Join(fixtures, "container-id-mongodb"), data, 0o600); err != nil {
		t.Fatal(err)
	}
	var out bytes.Buffer
	if err := RunDoctor(context.Background(), dir, &out); !errors.Is(err, ErrDoctorFindings) {
		t.Fatalf("%v\n%s", err, out.String())
	}
	if !strings.Contains(out.String(), "back up the volume") || !strings.Contains(out.String(), "mongodb is not running") {
		t.Fatal(out.String())
	}
	commands, _ := os.ReadFile(filepath.Join(fixtures, "commands"))
	if strings.Contains(string(commands), "exec id-mongodb ") {
		t.Fatal("doctor executed inside a stopped container")
	}
}

func TestDoctorHandlesUncreatedContainersAndMissingInstallation(t *testing.T) {
	dir, fixtures := doctorFixture(t)
	os.WriteFile(filepath.Join(fixtures, "no-containers"), nil, 0o600)
	var out bytes.Buffer
	if err := RunDoctor(context.Background(), dir, &out); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(out.String(), "container not created") {
		t.Fatal(out.String())
	}
	commands, _ := os.ReadFile(filepath.Join(fixtures, "commands"))
	if strings.Contains(string(commands), "exec ") {
		t.Fatal("doctor attempted runtime checks without running containers")
	}
	fakeDocker(t, `case "${1:-} ${2:-}" in
"compose config") echo 'no configuration file provided' >&2;exit 1 ;;
"info "|"info --format") printf '%s' '{"OSType":"linux","Architecture":"amd64","KernelVersion":"6.8.0","MemTotal":16777216000}' ;;
esac
`)
	out.Reset()
	absent := filepath.Join(t.TempDir(), "not-installed")
	if err := RunDoctor(context.Background(), absent, &out); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(absent); !os.IsNotExist(err) {
		t.Fatal("doctor created installation directory")
	}
	if !strings.Contains(out.String(), "host checks only") {
		t.Fatal(out.String())
	}
}

func TestDoctorContinuesAfterFatalJVMLogAndFindsJavaVersionMismatch(t *testing.T) {
	dir, fixtures := doctorFixture(t)
	t.Setenv("DOCTOR_JAVA_VERSION", "21.0.2")
	os.WriteFile(filepath.Join(fixtures, "log-id-proxy"), []byte("UnsupportedClassVersionError\npassword='must not appear'"), 0o600)
	var out bytes.Buffer
	if err := RunDoctor(context.Background(), dir, &out); !errors.Is(err, ErrDoctorFindings) {
		t.Fatal(err)
	}
	if !strings.Contains(out.String(), "JAR/runtime Java versions differ") || !strings.Contains(out.String(), "Redis local ping") || !strings.Contains(out.String(), "Java=21.0.2") || strings.Contains(out.String(), "must not appear") {
		t.Fatal(out.String())
	}
}

func TestDoctorCommandCancellationIsBounded(t *testing.T) {
	fakeDocker(t, "exec sleep 30\n")
	ctx, cancel := context.WithTimeout(context.Background(), 40*time.Millisecond)
	defer cancel()
	var out bytes.Buffer
	start := time.Now()
	if err := RunDoctor(ctx, t.TempDir(), &out); !errors.Is(err, ErrDoctorFindings) {
		t.Fatal(err)
	}
	if time.Since(start) > 2*time.Second {
		t.Fatal("doctor ignored command cancellation")
	}
}

func TestDoctorReportContainsNoRawInspectionEnvironment(t *testing.T) {
	dir, fixtures := doctorFixture(t)
	var container map[string]any
	data, _ := os.ReadFile(filepath.Join(fixtures, "container-id-proxy"))
	if err := json.Unmarshal(data, &container); err != nil {
		t.Fatal(err)
	}
	container["Config"].(map[string]any)["Env"] = []string{"CUSTOM_PRIVATE_TOKEN=opaque-value", "UNRELATED_SETTING=not-for-report"}
	data, _ = json.Marshal(container)
	os.WriteFile(filepath.Join(fixtures, "container-id-proxy"), data, 0o600)
	var out bytes.Buffer
	RunDoctor(context.Background(), dir, &out)
	if strings.Contains(out.String(), "opaque-value") || strings.Contains(out.String(), "not-for-report") {
		t.Fatal("raw container environment leaked")
	}
}

func TestDoctorRejectsInvalidExistingComposeInsteadOfReportingHostOnlySuccess(t *testing.T) {
	dir, _ := doctorFixture(t)
	os.WriteFile(filepath.Join(dir, "docker-compose.yml"), []byte("invalid: ["), 0o600)
	fakeDocker(t, `case "${1:-} ${2:-}" in
"compose config") echo 'invalid YAML' >&2;exit 1 ;;
"info "|"info --format") printf '%s' '{"OSType":"linux","Architecture":"amd64","KernelVersion":"6.8.0","MemTotal":16777216000}' ;;
esac
`)
	var out bytes.Buffer
	if err := RunDoctor(context.Background(), dir, &out); !errors.Is(err, ErrDoctorFindings) {
		t.Fatalf("%v\n%s", err, out.String())
	}
	if !strings.Contains(out.String(), "Compose configuration could not be resolved") {
		t.Fatal(out.String())
	}
}

func TestDoctorFindsWrongCachedImageWithoutPullingIt(t *testing.T) {
	fakeDocker(t, `case "${1:-} ${2:-}" in
"image inspect") echo linux/arm64 ;;
*) echo 'unexpected command' >&2;exit 99 ;;
esac
`)
	report := &doctorReport{}
	report.checkCachedImage(context.Background(), "", "redis", "redis:test", "amd64", map[string]bool{})
	if report.problems != 1 || !strings.Contains(report.text.String(), "does not match") {
		t.Fatal(report.text.String())
	}
}

func TestDoctorCanReportMissingDockerBeforeInstallation(t *testing.T) {
	t.Setenv("PATH", t.TempDir())
	var out bytes.Buffer
	if err := RunDoctor(context.Background(), t.TempDir(), &out); !errors.Is(err, ErrDoctorFindings) {
		t.Fatal(err)
	}
	if !strings.Contains(out.String(), "Dependency docker") || !strings.Contains(out.String(), "Docker daemon unavailable") {
		t.Fatal(out.String())
	}
}
