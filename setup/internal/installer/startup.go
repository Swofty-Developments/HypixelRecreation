package installer

import (
	"context"
	"encoding/json"
	"fmt"
	"sort"
	"strings"
	"time"
)

type startupContainer struct {
	RestartCount int
	State        struct {
		Status    string
		StartedAt string
		ExitCode  int
		OOMKilled bool
		Health    *struct {
			Status string
			Log    []struct {
				ExitCode int
				Output   string
			}
		}
	}
}

func inspectStartupContainer(ctx context.Context, dir, container string) (startupContainer, error) {
	out, err := dockerOutput(ctx, dir, "inspect", container, "--format", "{{json .}}")
	if err != nil {
		return startupContainer{}, err
	}
	var state startupContainer
	err = json.Unmarshal(out, &state)
	return state, err
}

func checkStartupState(state startupContainer, initial startupContainer) error {
	if state.State.Status != "running" {
		return fmt.Errorf("status %s, exit code %d, OOMKilled=%t", state.State.Status, state.State.ExitCode, state.State.OOMKilled)
	}
	if state.RestartCount != initial.RestartCount || state.State.StartedAt != initial.State.StartedAt {
		return fmt.Errorf("container restarted during startup")
	}
	if state.State.Health != nil && state.State.Health.Status == "unhealthy" {
		return fmt.Errorf("container is unhealthy")
	}
	return nil
}

func filterJVMOptionBanners(logs string) string {
	var out strings.Builder
	for _, line := range strings.Split(logs, "\n") {
		trimmed := strings.TrimSpace(line)
		if strings.HasPrefix(trimmed, "NOTE: Picked up JDK_JAVA_OPTIONS:") || strings.HasPrefix(trimmed, "Picked up JAVA_TOOL_OPTIONS:") {
			continue
		}
		out.WriteString(line)
		out.WriteByte('\n')
	}
	return out.String()
}

func startupLogError(logs string) error {
	filtered := filterJVMOptionBanners(logs)
	for _, pattern := range []string{"Exception in thread", "ExceptionInInitializerError", "NoClassDefFoundError", "NoSuchMethodError", "Couldn't pass ProxyInitializeEvent", "UnsupportedClassVersionError", "OutOfMemoryError", "Error occurred during initialization of VM", "Could not create the Java Virtual Machine", "A fatal error has been detected", "Unable to access jarfile", "Failed to load plugin", "Unable to load plugin"} {
		if strings.Contains(filtered, pattern) {
			return fmt.Errorf("startup log contains %q", pattern)
		}
	}
	return nil
}

func startupMarker(service string) string {
	switch {
	case service == "proxy":
		return "Loaded plugin skyblock"
	case service == "pack_server":
		return "Resource pack server started on "
	case strings.HasPrefix(service, "service_"):
		return "initialized!"
	case strings.HasPrefix(service, "hypixelcore_") || service == "prototype_lobby":
		return "Received server name:"
	}
	return ""
}

func startupOrder(project composeProject) []string {
	names := make([]string, 0, len(project.Services))
	for name := range project.Services {
		names = append(names, name)
	}
	priority := func(name string) int {
		switch name {
		case "mongodb":
			return 0
		case "redis":
			return 1
		case "proxy":
			return 2
		case "pico_limbo":
			return 3
		case "pack_server":
			return 4
		}
		if strings.HasPrefix(name, "service_") {
			return 5
		}
		return 6
	}
	sort.Slice(names, func(i, j int) bool {
		if priority(names[i]) != priority(names[j]) {
			return priority(names[i]) < priority(names[j])
		}
		return names[i] < names[j]
	})
	return names
}

func (r *Runner) startProject(ctx context.Context, dir string, project composeProject) error {
	initial := map[string]startupContainer{}
	for _, name := range startupOrder(project) {
		service := project.Services[name]
		if service.ContainerName == "" {
			return fmt.Errorf("service %s requires an explicit container_name for checked startup", name)
		}
		r.emit("Creating %s with automatic restarts disabled during startup", name)
		if err := Compose(ctx, dir, r.Events, "up", "--no-start", "--no-deps", "--no-build", name); err != nil {
			return err
		}
		if err := runStream(ctx, dir, r.Events, "docker", "update", "--restart=no", service.ContainerName); err != nil {
			return err
		}
		state, err := inspectStartupContainer(ctx, dir, service.ContainerName)
		if err != nil {
			return err
		}
		if state.State.Status != "running" {
			if err := runStream(ctx, dir, r.Events, "docker", "start", service.ContainerName); err != nil {
				return r.dependencyFailure(ctx, dir, name, service.ContainerName, err)
			}
			state, err = inspectStartupContainer(ctx, dir, service.ContainerName)
			if err != nil {
				return err
			}
		}
		initial[name] = state
		if err := r.waitReady(ctx, dir, name, project, state, 5*time.Minute, 5*time.Second); err != nil {
			return r.dependencyFailure(ctx, dir, name, service.ContainerName, err)
		}
		r.emit("%s is ready", name)
	}
	r.emit("Checking that all selected services stayed running")
	for _, name := range startupOrder(project) {
		state, err := inspectStartupContainer(ctx, dir, project.Services[name].ContainerName)
		if err == nil {
			err = checkStartupState(state, initial[name])
		}
		if err == nil {
			err = checkContainerLog(ctx, dir, project.Services[name].ContainerName, state.State.StartedAt)
		}
		if err != nil {
			return r.dependencyFailure(ctx, dir, name, project.Services[name].ContainerName, err)
		}
	}
	// Restore policies only after every selected service passed; failures never loop unattended.
	for _, name := range startupOrder(project) {
		service := project.Services[name]
		policy := service.Restart
		if policy == "" {
			policy = "no"
		}
		if err := runStream(ctx, dir, r.Events, "docker", "update", "--restart="+policy, service.ContainerName); err != nil {
			return err
		}
	}
	r.emit("All selected services are ready")
	return nil
}

func checkContainerLog(ctx context.Context, dir, container, since string) error {
	logs, err := dockerOutput(ctx, dir, "logs", "--since", since, "--tail", "300", container)
	if err != nil {
		return err
	}
	return startupLogError(string(logs))
}

func (r *Runner) waitReady(ctx context.Context, dir, name string, project composeProject, initial startupContainer, timeout, settle time.Duration) error {
	deadline, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	container := project.Services[name].ContainerName
	marker := startupMarker(name)
	readyAt := time.Time{}
	for {
		state, err := inspectStartupContainer(deadline, dir, container)
		if err != nil {
			return err
		}
		if err := checkStartupState(state, initial); err != nil {
			return err
		}
		logs, err := dockerOutput(deadline, dir, "logs", "--since", state.State.StartedAt, "--tail", "300", container)
		if err != nil {
			return err
		}
		if err := startupLogError(string(logs)); err != nil {
			return err
		}
		ready := (marker == "" || strings.Contains(string(logs), marker)) && (state.State.Health == nil || state.State.Health.Status == "healthy")
		if name == "pico_limbo" {
			if proxy := project.Services["proxy"].ContainerName; proxy != "" {
				_, err := dockerOutput(deadline, dir, "exec", proxy, "nc", "-z", "-w", "2", "pico_limbo", "65535")
				ready = ready && err == nil
			}
		}
		if ready {
			if readyAt.IsZero() {
				readyAt = time.Now()
			}
			if time.Since(readyAt) >= settle {
				return nil
			}
		} else {
			readyAt = time.Time{}
		}
		select {
		case <-deadline.Done():
			return fmt.Errorf("%s did not become ready within %s: %w", name, timeout, deadline.Err())
		case <-time.After(2 * time.Second):
		}
	}
}
