package sources

import (
	"net/url"
	"strings"
)

// WebDAVRootURL resolves baseURL plus the optional WebDAV root path the same
// way the Flutter client's parseRoot does for relative paths: root path
// segments are appended to the base URL path, and the result ends in a slash so
// relative hrefs resolve inside the root. Absolute URLs are never accepted as a
// root path (they would silently override the configured host).
func WebDAVRootURL(baseURL, rootPath string) string {
	rawBase := strings.TrimSpace(baseURL)
	rawRoot := strings.TrimSpace(rootPath)
	if rawRoot != "" {
		if parsed, err := url.Parse(rawRoot); err == nil && (parsed.Scheme != "" || parsed.Host != "") {
			return rawBase
		}
	}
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
