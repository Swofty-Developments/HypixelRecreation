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
