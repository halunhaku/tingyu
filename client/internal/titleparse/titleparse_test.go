package titleparse

import "testing"

func TestSmartTitleParserMatchesTheDartRules(t *testing.T) {
	cases := []struct {
		name                 string
		title, artist, album string
	}{
		{"01. 花海-周杰伦-魔杰座.wav", "花海", "周杰伦", "魔杰座"},
		{"周杰伦 - 晴天 - 叶惠美.flac", "晴天", "周杰伦", "叶惠美"},
		{"明明就 - 周杰伦.mp3", "明明就", "周杰伦", "未知专辑"},
		{"周杰伦 - 园游会 (Live).mp3", "园游会", "周杰伦", "未知专辑"},
		{"01. 晴天 - 周杰伦 [320k].mp3", "晴天", "周杰伦", "未知专辑"},
		{"song.flac", "song", "未知艺术家", "未知专辑"},
		{"无扩展名", "无扩展名", "未知艺术家", "未知专辑"},
	}
	for _, testCase := range cases {
		parsed := ParseFilename(testCase.name)
		if parsed.Title != testCase.title || parsed.Artist != testCase.artist || parsed.Album != testCase.album {
			t.Errorf("ParseFilename(%q) = %+v, want title=%q artist=%q album=%q",
				testCase.name, parsed, testCase.title, testCase.artist, testCase.album)
		}
	}
}

func TestParseFilenameUnescapesHTMLEntities(t *testing.T) {
	parsed := ParseFilename("树人的梦境 (The tree&#39;s dreamscape) - 房东的猫.flac")
	if got, want := parsed.Artist, "树人的梦境 (The tree's dreamscape)"; got != want {
		t.Errorf("Artist = %q, want %q", got, want)
	}
	if got, want := parsed.Title, "房东的猫"; got != want {
		t.Errorf("Title = %q, want %q", got, want)
	}
	if !parsed.AmbiguousOrder {
		t.Errorf("AmbiguousOrder = false, want true")
	}
}

func TestParseFilenameFiltersQualityTagSegments(t *testing.T) {
	cases := []struct {
		name                 string
		title, artist, album string
	}{
		{"清透 - 陈粒 - HQ.flac", "陈粒", "清透", "未知专辑"},
		{"弹古筝的政治老师 - 张碧晨 - HQ.flac", "张碧晨", "弹古筝的政治老师", "未知专辑"},
		{"清透 - 陈粒 - 320kbps.flac", "陈粒", "清透", "未知专辑"},
	}
	for _, testCase := range cases {
		parsed := ParseFilename(testCase.name)
		if parsed.Title != testCase.title || parsed.Artist != testCase.artist || parsed.Album != testCase.album {
			t.Errorf("ParseFilename(%q) = %+v, want title=%q artist=%q album=%q",
				testCase.name, parsed, testCase.title, testCase.artist, testCase.album)
		}
		if !parsed.AmbiguousOrder {
			t.Errorf("ParseFilename(%q).AmbiguousOrder = false, want true", testCase.name)
		}
	}
}

func TestIsNoiseAlbum(t *testing.T) {
	noise := []string{
		"HQ", "hq", "SQ", "FLAC", "Hi-Res", "HiRes", "HR",
		"320k", "128k", "192k", "256k", "320kbps",
		"无损", "高品质", "高品", "母带", "超品",
	}
	for _, s := range noise {
		if !IsNoiseAlbum(s) {
			t.Errorf("IsNoiseAlbum(%q) = false, want true", s)
		}
	}

	notNoise := []string{"", "清透", "陈粒", "专辑", "Song (Live)", "周杰伦"}
	for _, s := range notNoise {
		if IsNoiseAlbum(s) {
			t.Errorf("IsNoiseAlbum(%q) = true, want false", s)
		}
	}
}
