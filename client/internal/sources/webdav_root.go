package sources

import (
	"net/url"
	"strings"
)

// WebDAVRootURL resolves baseURL plus the optional WebDAV root path the same
// way the Flutter client's parseRoot does: an absolute root path wins, any
// other root path segments are appended to the base URL path, and the result
// ends in a slash so relative hrefs resolve inside the root.
func WebDAVRootURL(baseURL, rootPath string) string {
	rawRoot := strings.TrimSpace(rootPath)
	if rawRoot != "" {
		lower := strings.ToLower(rawRoot)
		if strings.HasPrefix(lower, "http://") || strings.HasPrefix(lower, "https://") {
			return rawRoot
		}
	}
	rawBase := strings.TrimSpace(baseURL)
	if rawRoot == "" {
		return rawBase
	}
	parsed, err := url.Parse(rawBase)
	if err != nil || parsed.Host == "" || (parsed.Scheme != "http" && parsed.Scheme != "https") {
		return rawBase
	}
	parsed.RawQuery = ""
	parsed.Fragment = ""
	path := strings.TrimRight(parsed.Path, "/")
	for _, segment := range strings.Split(rawRoot, "/") {
		if strings.TrimSpace(segment) == "" {
			continue
		}
		path += "/" + segment
	}
	if path == "" {
		path = "/"
	}
	if !strings.HasSuffix(path, "/") {
		path += "/"
	}
	parsed.Path = path
	parsed.RawPath = ""
	return parsed.String()
}
