package installer

import (
	"context"
	"encoding/json"
	"os"
	"os/exec"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
)

func TestGeneratedComposeHasNoRuntimeBuilder(t *testing.T) {
	yaml := ComposeYAML(DefaultConfig())
	if strings.Contains(yaml, "game_server_builder") {
		t.Fatal("builder is still a runtime dependency")
	}
	for _, expected := range []string{"&game_runtime", "<<: *game_runtime", "redis-data:/data", "--appendonly", "MaxRAMPercentage=70.0", "on-failure:3", "GAME_MEMORY_LIMIT", "SERVICE_MEMORY_LIMIT"} {
		if !strings.Contains(yaml, expected) {
			t.Fatalf("missing %s", expected)
		}
	}
}

func TestCheckedInAndGeneratedComposeRuntimeDefaultsMatch(t *testing.T) {
	if _, err := exec.LookPath("docker"); err != nil {
		t.Skip("Docker CLI required to validate Compose")
	}
	for _, key := range []string{"FORWARDING_SECRET", "RESTART_POLICY", "JDK_JAVA_OPTIONS", "GAME_MEMORY_LIMIT", "SERVICE_MEMORY_LIMIT", "MONGO_MEMORY_LIMIT", "REDIS_MEMORY_LIMIT", "PACK_MEMORY_LIMIT", "PROXY_MEMORY_LIMIT", "LIMBO_MEMORY_LIMIT", "COMPOSE_FILE", "COMPOSE_PROFILES", "COMPOSE_ENV_FILES"} {
		t.Setenv(key, "")
		os.Unsetenv(key)
	}
	root, _ := filepath.Abs("../../..")
	dir := t.TempDir()
	if err := os.WriteFile(filepath.Join(dir, "docker-compose.yml"), []byte(ComposeYAML(DefaultConfig())), 0o644); err != nil {
		t.Fatal(err)
	}
	read := func(dir string) map[string]map[string]any {
		t.Helper()
		out, err := dockerOutput(context.Background(), dir, "compose", "config", "--format", "json")
		if err != nil {
			t.Fatal(err)
		}
		var project struct{ Services map[string]map[string]any }
		if err := json.Unmarshal(out, &project); err != nil {
			t.Fatal(err)
		}
		return project.Services
	}
	generated, checked := read(dir), read(root)
	for _, service := range []string{"mongodb", "redis", "proxy", "pico_limbo", "pack_server", "service_party"} {
		for _, field := range []string{"image", "restart", "mem_limit", "healthcheck", "environment", "command", "pull_policy"} {
			if !reflect.DeepEqual(generated[service][field], checked[service][field]) {
				t.Fatalf("%s.%s differs: %v vs %v", service, field, generated[service][field], checked[service][field])
			}
		}
	}
	for name, service := range generated {
		if name == "game_server_builder" {
			t.Fatal(name)
		}
		if strings.HasPrefix(name, "hypixelcore_") {
			if service["build"] == nil || service["mem_limit"] == nil {
				t.Fatalf("%s has no build/resource definition", name)
			}
		}
	}
}
