package metadata

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestLRCLIBBadRequestFallsBackToSearch(t *testing.T) {
	searched := false
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/get" {
			w.WriteHeader(400)
			fmt.Fprint(w, "{}")
			return
		}
		searched = true
		fmt.Fprint(w, `[{"trackName":"一路向北","artistName":"周杰伦","duration":294,"syncedLyrics":"[00:01]后退"}]`)
	}))
	defer server.Close()
	p := &LRCLIB{HTTP: &HTTP{Client: server.Client()}, Endpoint: server.URL + "/get", SearchEndpoint: server.URL + "/search"}
	text, err := p.Lyrics(context.Background(), LyricsQuery{Title: "一路向北", Artist: "周杰伦", Duration: 294 * time.Second}, nil)
	if err != nil || text != "[00:01]后退" || !searched {
		t.Fatalf("text=%q err=%v searched=%v", text, err, searched)
	}
}

func TestLRCLIBMatchesPunctuationAndFeatureTitle(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/get" {
			w.WriteHeader(404)
			return
		}
		fmt.Fprint(w, `[
   {"trackName":"爸，我回来了","artistName":"周杰伦","duration":320,"syncedLyrics":"[00:01]标点"},
   {"trackName":"珊瑚海 (feat. 梁心颐)","artistName":"周杰伦","duration":255,"syncedLyrics":"[00:01]副标题"}
  ]`)
	}))
	defer server.Close()
	p := &LRCLIB{HTTP: &HTTP{Client: server.Client()}, Endpoint: server.URL + "/get", SearchEndpoint: server.URL + "/search"}

	text, err := p.Lyrics(context.Background(), LyricsQuery{Title: "爸 我回来了", Artist: "周杰伦", Duration: 320 * time.Second}, nil)
	if err != nil || text != "[00:01]标点" {
		t.Fatalf("punctuation: text=%q err=%v", text, err)
	}
	text, err = p.Lyrics(context.Background(), LyricsQuery{Title: "珊瑚海", Artist: "周杰伦", Duration: 255 * time.Second}, nil)
	if err != nil || text != "[00:01]副标题" {
		t.Fatalf("feature title: text=%q err=%v", text, err)
	}
}

func TestLRCLIBArtistAliasAcceptedWithTitleAndDuration(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/get" {
			w.WriteHeader(404)
			return
		}
		fmt.Fprint(w, `[
   {"trackName":"晴天","artistName":"Jay Chou","duration":269,"syncedLyrics":"[00:01]中英文别名"},
   {"trackName":"晴天","artistName":"翻唱歌手","duration":269,"syncedLyrics":"[00:01]同名翻唱"}
  ]`)
	}))
	defer server.Close()
	p := &LRCLIB{HTTP: &HTTP{Client: server.Client()}, Endpoint: server.URL + "/get", SearchEndpoint: server.URL + "/search"}

	// A Chinese/English alias is accepted when title and duration match; the
	// same-script cover singer is not.
	text, err := p.Lyrics(context.Background(), LyricsQuery{Title: "晴天", Artist: "周杰伦", Duration: 269 * time.Second}, nil)
	if err != nil || text != "[00:01]中英文别名" {
		t.Fatalf("text=%q err=%v", text, err)
	}
}

func TestLRCLIBMultiArtistContainment(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/get" {
			w.WriteHeader(404)
			return
		}
		fmt.Fprint(w, `[{"trackName":"珊瑚海","artistName":"周杰伦 / 梁心颐","duration":255,"syncedLyrics":"[00:01]合唱"}]`)
	}))
	defer server.Close()
	p := &LRCLIB{HTTP: &HTTP{Client: server.Client()}, Endpoint: server.URL + "/get", SearchEndpoint: server.URL + "/search"}
	text, err := p.Lyrics(context.Background(), LyricsQuery{Title: "珊瑚海", Artist: "周杰伦", Duration: 255 * time.Second}, nil)
	if err != nil || text != "[00:01]合唱" {
		t.Fatalf("text=%q err=%v", text, err)
	}
}
