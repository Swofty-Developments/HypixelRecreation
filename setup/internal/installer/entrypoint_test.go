package installer

import (
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

func TestApplicationEntrypointValidatesOnlyRequiredAssets(t *testing.T) {
	if _, err := exec.LookPath("jq"); err != nil {
		t.Skip("jq is required for entrypoint tests")
	}
	script, err := filepath.Abs("../../../configuration/entrypoint.sh")
	if err != nil {
		t.Fatal(err)
	}
	for _, tt := range []struct {
		name, command, jar, config, want, wantLaunch string
		worldAssets                                  bool
	}{
		{"missing command", "", "", "velocity-secret: placeholder\n", "SERVICE_CMD is required", "", false},
		{"missing JAR", "java -jar ServiceParty.jar", "", "velocity-secret: placeholder\n", "JAR is missing", "", false},
		{"invalid config", "java -jar ServiceParty.jar", "ServiceParty.jar", "host-name: localhost\n", "missing velocity-secret", "", false},
		{"game needs assets", "java -Xmx256m -jar HypixelCore.jar SKYBLOCK_HUB", "HypixelCore.jar", "velocity-secret: placeholder\n", "game server requires", "", false},
		{"game with assets launches", "java -Xmx256m -jar HypixelCore.jar SKYBLOCK_HUB", "HypixelCore.jar", "velocity-secret: placeholder\n", "", "launched -Xmx256m -jar HypixelCore.jar SKYBLOCK_HUB", true},
		{"service needs no world", "java -jar ServiceParty.jar", "ServiceParty.jar", "velocity-secret: placeholder\n", "", "launched -jar ServiceParty.jar", false},
	} {
		t.Run(tt.name, func(t *testing.T) {
			dir := t.TempDir()
			configDir := filepath.Join(dir, "configuration_files")
			if err := os.MkdirAll(configDir, 0o755); err != nil {
				t.Fatal(err)
			}
			if err := os.WriteFile(filepath.Join(configDir, "config.docker.yml"), []byte(tt.config), 0o644); err != nil {
				t.Fatal(err)
			}
			if tt.worldAssets {
				if err := os.MkdirAll(filepath.Join(configDir, "world"), 0o755); err != nil {
					t.Fatal(err)
				}
				if err := os.WriteFile(filepath.Join(configDir, "world", "hub.polar"), []byte("world"), 0o644); err != nil {
					t.Fatal(err)
				}
				if err := os.WriteFile(filepath.Join(configDir, "limbo.schem"), []byte("schem"), 0o644); err != nil {
					t.Fatal(err)
				}
			}
			if tt.jar != "" {
				if err := os.WriteFile(filepath.Join(dir, tt.jar), []byte("test jar"), 0o644); err != nil {
					t.Fatal(err)
				}
			}
			fakeBin := filepath.Join(dir, "bin")
			os.MkdirAll(fakeBin, 0o755)
			os.WriteFile(filepath.Join(fakeBin, "java"), []byte("#!/bin/sh\nprintf 'launched %s\\n' \"$*\"\n"), 0o755)
			cmd := exec.Command("sh", script)
			cmd.Dir = dir
			cmd.Env = append(os.Environ(), "PATH="+fakeBin+string(os.PathListSeparator)+os.Getenv("PATH"), "SERVICE_CMD="+tt.command, "FORWARDING_SECRET=a'&|\\b")
			out, err := cmd.CombinedOutput()
			if tt.want != "" {
				if err == nil || !strings.Contains(string(out), tt.want) {
					t.Fatalf("got %s, %v; want %s", out, err, tt.want)
				}
				if strings.Contains(string(out), "launched") {
					t.Fatal("invalid application was launched")
				}
			} else {
				if err != nil || !strings.Contains(string(out), tt.wantLaunch) {
					t.Fatalf("%s: %v", out, err)
				}
				data, _ := os.ReadFile(filepath.Join(dir, "configuration", "config.yml"))
				if !strings.Contains(string(data), `velocity-secret: "a'&|\\b"`) {
					t.Fatalf("secret was not safely encoded: %s", data)
				}
			}
		})
	}
}

func TestProxyEntrypointUsesDockerConfigWithoutHostConfigYAML(t *testing.T) {
	if _, err := exec.LookPath("jq"); err != nil {
		t.Skip("jq is required")
	}
	script, _ := filepath.Abs("../../../configuration/proxy-entrypoint.sh")
	dir := t.TempDir()
	for _, sub := range []string{"configuration_files", "plugins", "bin"} {
		if err := os.MkdirAll(filepath.Join(dir, sub), 0o755); err != nil {
			t.Fatal(err)
		}
	}
	for name, contents := range map[string]string{
		"velocity.jar": "jar", "plugins/SkyBlockProxy.jar": "jar", "configuration_files/config.docker.yml": "velocity-secret: placeholder\n", "configuration_files/velocity.toml": "bind = '0.0.0.0:25565'\n", "bin/java": "#!/bin/sh\necho proxy-launched\n", "bin/update-velocity": "#!/bin/sh\nexit 0\n",
	} {
		if err := os.WriteFile(filepath.Join(dir, name), []byte(contents), 0o755); err != nil {
			t.Fatal(err)
		}
	}
	cmd := exec.Command("sh", script)
	cmd.Dir = dir
	cmd.Env = append(os.Environ(), "PATH="+filepath.Join(dir, "bin")+string(os.PathListSeparator)+os.Getenv("PATH"), "FORWARDING_SECRET=test-secret")
	out, err := cmd.CombinedOutput()
	if err != nil || !strings.Contains(string(out), "proxy-launched") {
		t.Fatalf("%s: %v", out, err)
	}
}

func TestProxyEntrypointFallsBackWhenVelocityUpdateFails(t *testing.T) {
	if _, err := exec.LookPath("jq"); err != nil {
		t.Skip("jq is required")
	}
	script, _ := filepath.Abs("../../../configuration/proxy-entrypoint.sh")
	for _, tt := range []struct {
		name    string
		withJar bool
		want    string
	}{
		{"starts the jar in the image", true, "proxy-launched"},
		{"fails with no jar to start", false, "no velocity.jar to start"},
	} {
		t.Run(tt.name, func(t *testing.T) {
			dir := t.TempDir()
			for _, sub := range []string{"configuration_files", "plugins", "bin"} {
				if err := os.MkdirAll(filepath.Join(dir, sub), 0o755); err != nil {
					t.Fatal(err)
				}
			}
			files := map[string]string{
				"plugins/SkyBlockProxy.jar": "jar", "configuration_files/config.docker.yml": "velocity-secret: placeholder\n", "configuration_files/velocity.toml": "bind = '0.0.0.0:25565'\n", "bin/java": "#!/bin/sh\necho proxy-launched\n", "bin/update-velocity": "#!/bin/sh\nexit 1\n",
			}
			if tt.withJar {
				files["velocity.jar"] = "jar"
			}
			for name, contents := range files {
				if err := os.WriteFile(filepath.Join(dir, name), []byte(contents), 0o755); err != nil {
					t.Fatal(err)
				}
			}
			cmd := exec.Command("sh", script)
			cmd.Dir = dir
			cmd.Env = append(os.Environ(), "PATH="+filepath.Join(dir, "bin")+string(os.PathListSeparator)+os.Getenv("PATH"), "FORWARDING_SECRET=test-secret")
			out, err := cmd.CombinedOutput()
			if tt.withJar {
				if err != nil || !strings.Contains(string(out), tt.want) {
					t.Fatalf("%s: %v", out, err)
				}
				return
			}
			if err == nil || !strings.Contains(string(out), tt.want) || strings.Contains(string(out), "proxy-launched") {
				t.Fatalf("%s: %v", out, err)
			}
		})
	}
}
