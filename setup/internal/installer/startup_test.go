package installer

import (
	"context"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestStartupOrderKeepsDependenciesAheadOfApplications(t *testing.T) {
	p := composeProject{Services: map[string]composeService{}}
	for _, s := range []string{"hypixelcore_hub", "service_party", "pack_server", "proxy", "redis", "mongodb", "pico_limbo"} {
		p.Services[s] = composeService{}
	}
	got := strings.Join(startupOrder(p), ",")
	if got != "mongodb,redis,proxy,pico_limbo,pack_server,service_party,hypixelcore_hub" {
		t.Fatal(got)
	}
}

func TestStartupRejectsExitZeroAndRestarts(t *testing.T) {
	initial := startupContainer{}
	initial.State.Status, initial.State.StartedAt = "running", "first"
	if err := checkStartupState(initial, initial); err != nil {
		t.Fatal(err)
	}
	for _, change := range []func(*startupContainer){
		func(c *startupContainer) { c.State.Status = "exited" },
		func(c *startupContainer) { c.RestartCount++ },
		func(c *startupContainer) { c.State.StartedAt = "second" },
	} {
		current := initial
		change(&current)
		if err := checkStartupState(current, initial); err == nil {
			t.Fatal("accepted exited or restarted container")
		}
	}
}

func TestWaitReadyRequiresProxyPluginAndHealthyPort(t *testing.T) {
	fakeDocker(t, `case "$1" in
inspect) printf '%s' '{"State":{"Status":"running","StartedAt":"first","Health":{"Status":"healthy"}}}' ;;
logs) printf '%s' "${TEST_LOGS:-}" ;;
esac
`)
	p := composeProject{Services: map[string]composeService{"proxy": {ContainerName: "proxy"}}}
	initial, err := inspectStartupContainer(context.Background(), "", "proxy")
	if err != nil {
		t.Fatal(err)
	}
	r := NewRunner("")
	if err := r.waitReady(context.Background(), "", "proxy", p, initial, 30*time.Millisecond, 0); err == nil {
		t.Fatal("a listening proxy without the plugin was accepted")
	}
	t.Setenv("TEST_LOGS", "Loaded plugin skyblock")
	if err := r.waitReady(context.Background(), "", "proxy", p, initial, time.Second, 0); err != nil {
		t.Fatal(err)
	}
}

func TestStartupFailureStopsAdvancingAndDoesNotEnableRestarts(t *testing.T) {
	log := filepath.Join(t.TempDir(), "commands")
	t.Setenv("TEST_COMMANDS", log)
	fakeDocker(t, `printf '%s\n' "$*" >> "$TEST_COMMANDS"
case "$1" in
inspect) printf '%s' '{"State":{"Status":"exited","ExitCode":1,"StartedAt":"first"}}' ;;
esac
`)
	project := composeProject{Services: map[string]composeService{
		"proxy":           {ContainerName: "proxy", Restart: "on-failure:3"},
		"hypixelcore_hub": {ContainerName: "hub", Restart: "on-failure:3"},
	}}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	if err := NewRunner("").startProject(ctx, "", project); err == nil {
		t.Fatal("startup succeeded")
	}
	data, _ := os.ReadFile(log)
	commands := string(data)
	if !strings.Contains(commands, "up --no-start --no-deps --no-build proxy") || !strings.Contains(commands, "update --restart=no proxy") {
		t.Fatal(commands)
	}
	if strings.Contains(commands, "hypixelcore_hub") || strings.Contains(commands, "--restart=on-failure") {
		t.Fatal(commands)
	}
}

func TestFatalJVMLogsAreNotReadiness(t *testing.T) {
	for _, s := range []string{"UnsupportedClassVersionError", "Error occurred during initialization of VM", "java.lang.OutOfMemoryError", "Exception in thread main", "Loaded plugin skyblock\nCouldn't pass ProxyInitializeEvent to skyblock"} {
		if startupLogError("initialized!\n"+s) == nil {
			t.Fatal(s)
		}
	}
	if err := startupLogError("NOTE: Picked up JDK_JAVA_OPTIONS: -Xms64m -XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError\nPicked up JAVA_TOOL_OPTIONS: --enable-native-access=ALL-UNNAMED\nService PARTY initialized!"); err != nil {
		t.Fatal(err)
	}
	if hints := doctorLogHints("NOTE: Picked up JDK_JAVA_OPTIONS: -Xms64m -XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError\nService PARTY initialized!"); len(hints) != 0 {
		t.Fatalf("JVM option banner triggered false hint: %v", hints)
	}
}

func TestSuccessfulStartupRestoresPoliciesAfterAllServicesPass(t *testing.T) {
	log := filepath.Join(t.TempDir(), "commands")
	t.Setenv("TEST_COMMANDS", log)
	fakeDocker(t, `printf '%s\n' "$*" >> "$TEST_COMMANDS"
case "$1" in
inspect) printf '%s' '{"State":{"Status":"running","StartedAt":"first"}}' ;;
esac
`)
	project := composeProject{Services: map[string]composeService{
		"mongodb": {ContainerName: "mongo", Restart: "on-failure:3"},
		"redis":   {ContainerName: "redis", Restart: "unless-stopped"},
	}}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	if err := NewRunner("").startProject(ctx, "", project); err != nil {
		t.Fatal(err)
	}
	data, _ := os.ReadFile(log)
	commands := string(data)
	lastCheck := strings.LastIndex(commands, "logs --since first --tail 300 redis")
	for _, policy := range []string{"update --restart=on-failure:3 mongo", "update --restart=unless-stopped redis"} {
		if index := strings.Index(commands, policy); index <= lastCheck {
			t.Fatalf("policy restored before final readiness check: %s", commands)
		}
	}
}

func TestJVMOptionBannersDoNotHideRealOutOfMemoryErrors(t *testing.T) {
	banners := "  NOTE: Picked up JDK_JAVA_OPTIONS: -XX:+ExitOnOutOfMemoryError\n\tPicked up JAVA_TOOL_OPTIONS: -XX:+ExitOnOutOfMemoryError\n"
	for _, tt := range []struct {
		name, logs string
		wantOOM    bool
	}{
		{"banners only", banners + "Service PARTY initialized!", false},
		{"error after banners", banners + "java.lang.OutOfMemoryError: Java heap space", true},
		{"error before banners", "java.lang.OutOfMemoryError: Metaspace\n" + banners, true},
	} {
		t.Run(tt.name, func(t *testing.T) {
			err := startupLogError(tt.logs)
			if tt.wantOOM {
				if err == nil || !strings.Contains(err.Error(), "OutOfMemoryError") {
					t.Fatalf("expected startup OOM failure, got %v", err)
				}
			} else if err != nil {
				t.Fatalf("JVM option banners caused startup failure: %v", err)
			}
			hints := doctorLogHints(tt.logs)
			if tt.wantOOM {
				if len(hints) != 1 || !strings.Contains(hints[0], "Java exhausted memory") {
					t.Fatalf("expected doctor OOM hint, got %v", hints)
				}
			} else if len(hints) != 0 {
				t.Fatalf("JVM option banners caused doctor hints: %v", hints)
			}
		})
	}
}

func TestLimboReadinessOnlyProbesAnAvailableProxy(t *testing.T) {
	for _, tt := range []struct {
		name, proxy, probeExit string
		includeProxy           bool
		wantReady              bool
	}{
		{"no proxy service", "", "0", false, true},
		{"unnamed proxy", "", "0", true, true},
		{"reachable through proxy", "test-proxy", "0", true, true},
		{"unreachable through proxy", "test-proxy", "1", true, false},
	} {
		t.Run(tt.name, func(t *testing.T) {
			commandsPath := filepath.Join(t.TempDir(), "commands")
			t.Setenv("TEST_COMMANDS", commandsPath)
			t.Setenv("TEST_PROBE_EXIT", tt.probeExit)
			fakeDocker(t, `printf '%s\n' "$*" >> "$TEST_COMMANDS"
case "$*" in
"inspect test-limbo --format {{json .}}") printf '%s' '{"State":{"Status":"running","StartedAt":"first"}}' ;;
"logs --since first --tail 300 test-limbo") ;;
"exec test-proxy nc -z -w 2 pico_limbo 65535") exit "$TEST_PROBE_EXIT" ;;
*) echo "unexpected Docker command: $*" >&2; exit 99 ;;
esac
`)
			project := composeProject{Services: map[string]composeService{
				"pico_limbo": {ContainerName: "test-limbo"},
			}}
			if tt.includeProxy {
				project.Services["proxy"] = composeService{ContainerName: tt.proxy}
			}
			initial := startupContainer{}
			initial.State.Status, initial.State.StartedAt = "running", "first"
			timeout := 5 * time.Second
			if !tt.wantReady {
				timeout = 250 * time.Millisecond
			}
			err := NewRunner("").waitReady(context.Background(), "", "pico_limbo", project, initial, timeout, 0)
			if tt.wantReady && err != nil {
				t.Fatal(err)
			}
			if !tt.wantReady && (err == nil || !strings.Contains(err.Error(), "did not become ready")) {
				t.Fatalf("expected readiness timeout, got %v", err)
			}
			data, err := os.ReadFile(commandsPath)
			if err != nil {
				t.Fatal(err)
			}
			probed := strings.Contains(string(data), "exec ")
			if probed != (tt.proxy != "") {
				t.Fatalf("unexpected proxy probe:\n%s", data)
			}
		})
	}
}
