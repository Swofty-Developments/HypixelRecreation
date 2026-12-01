package installer

import (
	"strings"
	"testing"
)

func TestDockerFailureReasonPrefersTheActualError(t *testing.T) {
	out := []byte("Client:\n Version: 27.3.1\n\n" +
		"ERROR: permission denied while trying to connect to the Docker daemon socket at unix:///var/run/docker.sock\n" +
		"errors pretty printing info\n")
	got := dockerFailureReason(out)
	want := "ERROR: permission denied while trying to connect to the Docker daemon socket at unix:///var/run/docker.sock"
	if got != want {
		t.Fatalf("got %q, want %q", got, want)
	}
}

func TestDockerFailureReasonFindsAConnectionRefusal(t *testing.T) {
	out := []byte("Cannot connect to the Docker daemon at unix:///var/run/docker.sock. Is the docker daemon running?\n")
	if got := dockerFailureReason(out); got == "" {
		t.Fatal("expected the connection failure to be reported")
	}
}

func TestDockerFailureReasonIgnoresOrdinaryOutput(t *testing.T) {
	if got := dockerFailureReason([]byte("Client:\n Version: 27.3.1\n")); got != "" {
		t.Fatalf("expected no reason, got %q", got)
	}
}

func TestStaleSessionIsReportedSeparatelyFromAMissingGroup(t *testing.T) {
	report := DependencyReport{}
	dep := dockerDaemonDependency(Platform{Systemd: true}, &report, "")
	if !report.Relogin && dep.Name == "docker daemon access" {
		t.Fatal("a group problem must ask the user to log in again")
	}
	if dep.Name == "docker daemon" && report.Relogin {
		t.Fatal("a dead daemon must not be reported as a login problem")
	}
}

func TestDockerRepositoryUsesUpstreamDistribution(t *testing.T) {
	tests := []struct{ name, release, want, reject string }{
		{"Ubuntu", "ID=ubuntu\nVERSION_CODENAME=noble\n", "linux/ubuntu noble stable", "linux/debian"},
		{"Debian", "ID=debian\nVERSION_CODENAME=bookworm\n", "linux/debian bookworm stable", "linux/ubuntu"},
		{"Mint", "ID=linuxmint\nID_LIKE=\"ubuntu debian\"\nVERSION_CODENAME=wilma\nUBUNTU_CODENAME=noble\n", "linux/ubuntu noble stable", "wilma stable"},
		{"Unknown Debian derivative", "ID=kali\nID_LIKE=debian\nVERSION_CODENAME=kali-rolling\n", "", ""},
		{"Missing codename", "ID=ubuntu\n", "", ""},
		{"RHEL", "ID=rhel\nVERSION_ID=9\n", "linux/rhel/docker-ce.repo", "linux/centos"},
		{"Fedora DNF5", "ID=fedora\nVERSION_ID=41\n", "config-manager addrepo --from-repofile", "--add-repo"},
		{"Unknown RHEL derivative", "ID=custom\nID_LIKE=rhel\n", "", ""},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := strings.Join(dockerEngineCommands(parseDistribution(strings.NewReader(tt.release))), "\n")
			if tt.want == "" && got != "" {
				t.Fatalf("guessed install commands: %s", got)
			}
			if tt.want != "" && !strings.Contains(got, tt.want) {
				t.Fatalf("missing %q in %s", tt.want, got)
			}
			if tt.reject != "" && strings.Contains(got, tt.reject) {
				t.Fatalf("unexpected %q in %s", tt.reject, got)
			}
		})
	}
}
