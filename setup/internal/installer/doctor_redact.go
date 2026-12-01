package installer

import (
	"encoding/json"
	"net/url"
	"regexp"
	"sort"
	"strconv"
	"strings"
)

var doctorSecretKey = regexp.MustCompile(`(?i)secret|password|passwd|(?:^|[_-])pwd(?:$|[_-])|token|api[_-]?key|credential|dsn|private[_-]?key`)
var doctorANSI = regexp.MustCompile("\x1b\\[[0-?]*[ -/]*[@-~]")
var doctorURIAuth = regexp.MustCompile(`(?i)([a-z][a-z0-9+.-]*://)[^/\s<>"'@]+@`)
var doctorQueryAuth = regexp.MustCompile(`(?i)([?&](?:password|passwd|pwd|token|access_token|api_key|apikey|secret|signature|sig)=)[^&#\s"'<>]+`)
var doctorAssignment = regexp.MustCompile(`(?im)((?:"|')?[\w.-]*(?:secret|password|passwd|pwd|token|api[_-]?key|credential|dsn|private[_-]?key)[\w.-]*(?:"|')?\s*[:=]\s*)(?:"(?:\\.|[^"\\])*"|'(?:''|[^'])*'|[^\s,;]+)`)
var doctorAuthorization = regexp.MustCompile(`(?im)((?:"|')?authorization(?:"|')?\s*[:=]\s*(?:"|'|\[)?)(?:Bearer|Basic)\s+[A-Za-z0-9._~+/=-]+`)
var doctorPrivateKey = regexp.MustCompile(`(?s)-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----.*?-----END [A-Z0-9 ]*PRIVATE KEY-----`)

func doctorScalar(value string) string {
	value = strings.TrimSpace(value)
	if len(value) > 0 && (value[0] == '\'' || value[0] == '"') {
		quote := value[0]
		for i := 1; i < len(value); i++ {
			if quote == '"' && value[i] == '\\' {
				i++
				continue
			}
			if value[i] != quote {
				continue
			}
			if quote == '\'' && i+1 < len(value) && value[i+1] == '\'' {
				i++
				continue
			}
			scalar := value[:i+1]
			if quote == '"' {
				if decoded, err := strconv.Unquote(scalar); err == nil {
					return decoded
				}
			}
			return strings.ReplaceAll(scalar[1:len(scalar)-1], "''", "'")
		}
	}
	value, _, _ = strings.Cut(value, " #")
	return strings.TrimSpace(value)
}

func doctorFileValues(contents string) map[string]string {
	values := map[string]string{}
	for _, line := range strings.Split(contents, "\n") {
		line = strings.TrimSpace(strings.TrimPrefix(strings.TrimSpace(line), "export "))
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		separator := strings.IndexAny(line, "=:")
		if separator < 0 {
			continue
		}
		key := strings.Trim(strings.TrimSpace(line[:separator]), `"'`)
		values[key] = doctorScalar(line[separator+1:])
	}
	return values
}

func doctorCollectSecrets(values map[string]string, secrets *[]string) {
	for key, value := range values {
		if doctorSecretKey.MatchString(key) && value != "" {
			*secrets = append(*secrets, value)
		}
		if parsed, err := url.Parse(value); err == nil {
			if parsed.User != nil {
				*secrets = append(*secrets, parsed.User.Username())
				if password, ok := parsed.User.Password(); ok {
					*secrets = append(*secrets, password)
				}
			}
			for queryKey, queryValues := range parsed.Query() {
				if doctorSecretKey.MatchString(queryKey) {
					*secrets = append(*secrets, queryValues...)
				}
			}
		}
	}
}

func doctorRedact(text string, secrets []string) string {
	text = doctorANSI.ReplaceAllString(text, "")
	text = doctorPrivateKey.ReplaceAllString(text, "[REDACTED PRIVATE KEY]")
	variants := map[string]bool{}
	for _, secret := range secrets {
		if secret == "" {
			continue
		}
		encoded, _ := json.Marshal(secret)
		for _, value := range []string{secret, string(encoded[1 : len(encoded)-1]), strings.ReplaceAll(secret, "'", "''"), url.QueryEscape(secret), url.PathEscape(secret)} {
			if value != "" {
				variants[value] = true
			}
		}
	}
	patterns := make([]string, 0, len(variants))
	for value := range variants {
		patterns = append(patterns, value)
	}
	sort.Slice(patterns, func(i, j int) bool { return len(patterns[i]) > len(patterns[j]) })
	replacements := make([]string, 0, len(patterns)*2)
	for _, value := range patterns {
		replacements = append(replacements, value, "[REDACTED]")
	}
	if len(replacements) > 0 {
		text = strings.NewReplacer(replacements...).Replace(text)
	}
	text = doctorURIAuth.ReplaceAllString(text, "${1}[REDACTED]@")
	text = doctorQueryAuth.ReplaceAllString(text, "${1}[REDACTED]")
	text = doctorAuthorization.ReplaceAllString(text, "${1}[REDACTED]")
	text = doctorAssignment.ReplaceAllString(text, "${1}[REDACTED]")
	return strings.Map(func(r rune) rune {
		if r < 32 && r != '\n' && r != '\t' {
			return -1
		}
		return r
	}, text)
}
