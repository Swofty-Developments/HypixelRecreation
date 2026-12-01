package installer

import (
	"encoding/json"
	"net/url"
	"strings"
	"testing"
)

func TestDoctorRedactsKnownSecretsBeforePartialCredentialPatterns(t *testing.T) {
	secret := "p@ss 'word' & \\\"extra\\\""
	encoded, _ := json.Marshal(secret)
	for _, value := range []string{secret, string(encoded[1 : len(encoded)-1]), url.QueryEscape(secret), url.PathEscape(secret), strings.ReplaceAll(secret, "'", "''")} {
		got := doctorRedact("context: "+value, []string{secret})
		if got != "context: [REDACTED]" {
			t.Fatalf("secret variant was not redacted: %q", got)
		}
	}
	got := doctorRedact("PASSWORD=some full secret\nFORWARDING_SECRET=another secret", []string{"some full secret", "another secret"})
	if strings.Contains(got, "full secret") || strings.Contains(got, "another secret") {
		t.Fatal(got)
	}
}

func TestDoctorRedactsCommonCredentialsWithoutConfiguration(t *testing.T) {
	tests := []string{
		"mongodb+srv://dbuser:p%40ssword@database.example/db",
		"rediss://default:redis-password@redis.example:6379",
		"https://apiuser:passcode@example.com/path?token=signed-token&mode=read",
		`{"password": "long secret with spaces", "apiKey":"apikey-value"}`,
		`velocity-secret: 'quote''secret'`,
		"Authorization: Bearer eyJhbGci.example.signature",
		`{"Authorization":"Bearer json-header-token"}`,
		"Authorization=[Bearer java-header-token]",
		"authorization: Basic dXNlcjpwYXNzd29yZA==",
		"https://example.com/?access_token=access-token&signature=signature-value",
		"PASSWORD=dotenv-password\nredis.password=property-password\npwd=short-password",
		"-----BEGIN PRIVATE KEY-----\nprivate-material\n-----END PRIVATE KEY-----",
	}
	forbidden := []string{"json-header-token", "java-header-token", "dbuser", "p%40ssword", "redis-password", "apiuser", "passcode", "signed-token", "long secret", "apikey-value", "quote''secret", "eyJhbGci", "dXNlcjpwYXNzd29yZA==", "access-token", "signature-value", "dotenv-password", "property-password", "short-password", "private-material"}
	for _, input := range tests {
		got := doctorRedact(input, nil)
		for _, value := range forbidden {
			if strings.Contains(got, value) {
				t.Fatalf("credential %q remains in %q", value, got)
			}
		}
		if !strings.Contains(got, "REDACTED") {
			t.Fatalf("nothing was redacted: %s", got)
		}
	}
}

func TestDoctorCollectsEncodedURIAndFileSecrets(t *testing.T) {
	values := doctorFileValues("export FORWARDING_SECRET='forward secret'\nmongodb: 'mongodb://account:db%20password@mongodb'\nredis-uri: redis://user:cache-pass@redis\napi-url: https://example.com/?token=query-pass\n# password: ignored\n")
	secrets := []string{}
	doctorCollectSecrets(values, &secrets)
	output := doctorRedact("forward secret / db password / cache-pass / query-pass", secrets)
	for _, secret := range []string{"forward secret", "db password", "cache-pass", "query-pass"} {
		if strings.Contains(output, secret) {
			t.Fatal(output)
		}
	}
}

func TestDoctorStripsTerminalColorBeforeSecretMatching(t *testing.T) {
	got := doctorRedact("secret value: super\x1b[31msecret\x1b[0m\x07", []string{"supersecret"})
	if strings.Contains(got, "super") || strings.Contains(got, "\x1b") || strings.Contains(got, "\x07") {
		t.Fatal(got)
	}
}

func TestDoctorScalarHandlesQuotedCommentsWithoutExposingSecretFragments(t *testing.T) {
	for raw, want := range map[string]string{
		"'a # private secret' # note": "a # private secret",
		`"escaped \"secret\"" # note`: `escaped "secret"`,
		"'quote''secret' # note":      "quote'secret",
		"unquoted-secret # note":      "unquoted-secret",
	} {
		if got := doctorScalar(raw); got != want {
			t.Fatalf("%q: got %q, want %q", raw, got, want)
		}
	}
}
