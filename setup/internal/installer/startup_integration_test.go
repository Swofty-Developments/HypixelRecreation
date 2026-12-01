package installer

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"os"
	"strings"
	"testing"
	"time"
)

func TestCheckedStartupWithDocker(t *testing.T) {
	if os.Getenv("HYPIXEL_STARTUP_DOCKER_TEST") != "1" {
		t.Skip("set HYPIXEL_STARTUP_DOCKER_TEST=1 for a single-container Docker probe")
	}
	dir := t.TempDir()
	name := fmt.Sprintf("hypixel-startup-test-%d", os.Getpid())
	yaml := fmt.Sprintf(`name: %s
services:
  redis:
    image: redis:8.12.0-trixie
    container_name: %s
    restart: on-failure:3
    mem_limit: 256m
    healthcheck:
      test: ["CMD", "redis-cli", "ping"]
      interval: 1s
      timeout: 3s
      retries: 10
`, name, name)
	if err := os.WriteFile(dir+"/docker-compose.yml", []byte(yaml), 0o644); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		if _, err := dockerOutput(ctx, dir, "compose", "down", "--volumes"); err != nil {
			t.Error(err)
		}
	})
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	r := NewRunner(dir)
	if err := r.Start(ctx, dir); err != nil {
		close(r.Events)
		for event := range r.Events {
			t.Log(event.Line)
		}
		t.Fatal(err)
	}
	out, err := dockerOutput(ctx, dir, "inspect", name, "--format", "{{.HostConfig.RestartPolicy.Name}}:{{.HostConfig.RestartPolicy.MaximumRetryCount}}")
	if err != nil || strings.TrimSpace(string(out)) != "on-failure:3" {
		t.Fatalf("restart policy was not restored: %s %v", out, err)
	}
	before, err := inspectStartupContainer(ctx, dir, name)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := dockerOutput(ctx, dir, "exec", name, "redis-cli", "SET", "doctor-probe", "keep"); err != nil {
		t.Fatal(err)
	}
	var report bytes.Buffer
	if err := RunDoctor(ctx, dir, &report); err != nil {
		t.Fatalf("doctor rejected healthy Redis: %v\n%s", err, report.String())
	}
	after, err := inspectStartupContainer(ctx, dir, name)
	if err != nil {
		t.Fatal(err)
	}
	if err := checkStartupState(after, before); err != nil {
		t.Fatalf("doctor changed the running container: %v", err)
	}
	value, err := dockerOutput(ctx, dir, "exec", name, "redis-cli", "GET", "doctor-probe")
	if err != nil || strings.TrimSpace(string(value)) != "keep" {
		t.Fatalf("doctor changed database data: %s %v", value, err)
	}
	if _, err := dockerOutput(ctx, dir, "stop", name); err != nil {
		t.Fatal(err)
	}
	before, err = inspectStartupContainer(ctx, dir, name)
	if err != nil {
		t.Fatal(err)
	}
	report.Reset()
	if err := RunDoctor(ctx, dir, &report); !errors.Is(err, ErrDoctorFindings) {
		t.Fatalf("doctor did not report stopped Redis: %v\n%s", err, report.String())
	}
	after, err = inspectStartupContainer(ctx, dir, name)
	if err != nil || after.State.Status != "exited" || after.State.StartedAt != before.State.StartedAt || after.RestartCount != before.RestartCount {
		t.Fatalf("doctor started/restarted the stopped container: %v", err)
	}

}
