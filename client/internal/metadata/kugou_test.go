package metadata

import (
	"context"
	"encoding/base64"
	"fmt"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestKugouSearchReturnsDownloadReadyCandidates(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if got := r.URL.Query().Get("keyword"); got != "周杰伦 - 珊瑚海" {
			t.Errorf("keyword=%q", got)
		}
		fmt.Fprint(w, `{"status":200,"candidates":[
			{"id":"136725046","accesskey":"7BA6681FA640C5A9C5D6AB45A0E8E3C8","song":"珊瑚海","singer":"周杰伦、Lara梁心颐","duration":255623,"product_from":"官方推荐歌词"},
			{"id":"171944039","accesskey":"A72CFB4A22E2ED018D73EC7665107417","song":"珊瑚海","singer":"周杰伦、Lara梁心颐","duration":255623,"product_from":"ugc"}
		]}`)
	}))
	defer server.Close()
	p := &Kugou{HTTP: &HTTP{Client: server.Client()}, SearchEndpoint: server.URL}
	hits, err := p.Search(context.Background(), SearchQuery{Title: "珊瑚海", Artist: "周杰伦"}, 5)
	if err != nil {
		t.Fatalf("err=%v", err)
	}
	if len(hits) != 2 {
		t.Fatalf("hits=%+v", hits)
	}
	first := hits[0]
	if first.Provider != "kugou" || first.Title != "珊瑚海" || first.Artist != "周杰伦、Lara梁心颐" {
		t.Fatalf("first=%+v", first)
	}
	if first.Duration != 255623*time.Millisecond {
		t.Fatalf("duration=%v", first.Duration)
	}
	if first.SourceID != "136725046:7BA6681FA640C5A9C5D6AB45A0E8E3C8" {
		t.Fatalf("sourceID=%q", first.SourceID)
	}
}

func TestKugouLyricsDecodesBase64LRC(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if got := r.URL.Query().Get("fmt"); got != "lrc" {
			t.Errorf("fmt=%q", got)
		}
		if got := r.URL.Query().Get("id"); got != "136725046" {
			t.Errorf("id=%q", got)
		}
		if got := r.URL.Query().Get("accesskey"); got != "7BA6681FA640C5A9C5D6AB45A0E8E3C8" {
			t.Errorf("accesskey=%q", got)
		}
		content := base64.StdEncoding.EncodeToString([]byte("\ufeff[00:01.00]測試 歌詞"))
		fmt.Fprintf(w, `{"status":200,"fmt":"lrc","contenttype":1,"content":%q}`, content)
	}))
	defer server.Close()
	p := &Kugou{HTTP: &HTTP{Client: server.Client()}, DownloadEndpoint: server.URL}
	text, err := p.Lyrics(context.Background(), LyricsQuery{Title: "珊瑚海"}, &Candidate{SourceID: "136725046:7BA6681FA640C5A9C5D6AB45A0E8E3C8"})
	if err != nil || text != "[00:01.00]测试 歌词" {
		t.Fatalf("text=%q err=%v", text, err)
	}
}

func TestKugouLyricsWithoutCandidateSearchesAndDownloads(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Query().Get("accesskey") {
		case "":
			fmt.Fprint(w, `{"status":200,"candidates":[{"id":"1","accesskey":"{{SECRET_abc}}","song":"晴天","singer":"周杰伦","duration":269000,"product_from":"官方推荐歌词"}]}`)
		default:
			content := base64.StdEncoding.EncodeToString([]byte("[00:01.00]歌词"))
			fmt.Fprintf(w, `{"status":200,"fmt":"lrc","contenttype":1,"content":%q}`, content)
		}
	}))
	defer server.Close()
	p := &Kugou{HTTP: &HTTP{Client: server.Client()}, SearchEndpoint: server.URL, DownloadEndpoint: server.URL}
	text, err := p.Lyrics(context.Background(), LyricsQuery{Title: "晴天", Artist: "周杰伦", Duration: 269 * time.Second}, nil)
	if err != nil || text != "[00:01.00]歌词" {
		t.Fatalf("text=%q err=%v", text, err)
	}
}

func TestKugouLyricsEmptyContent(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, `{"status":200,"fmt":"lrc","content":""}`)
	}))
	defer server.Close()
	p := &Kugou{HTTP: &HTTP{Client: server.Client()}, DownloadEndpoint: server.URL}
	text, err := p.Lyrics(context.Background(), LyricsQuery{Title: "珊瑚海"}, &Candidate{SourceID: "1:{{SECRET_abc}}"})
	if err != nil || text != "" {
		t.Fatalf("text=%q err=%v", text, err)
	}
}

func TestKugouSearchFallsBackToSongHash(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/song":
			fmt.Fprint(w, `{"status":1,"data":{"info":[{"hash":"90e34f0c582168e7ea857915771ab220","songname":"珊瑚海","singername":"周杰伦、Lara梁心颐","duration":255}]}}`)
		case "/search":
			if got := r.URL.Query().Get("hash"); got == "" {
				fmt.Fprint(w, `{"status":200,"candidates":[]}`)
				return
			}
			fmt.Fprint(w, `{"status":200,"candidates":[{"id":"136725046","accesskey":"7BA6681FA640C5A9C5D6AB45A0E8E3C8","song":"珊瑚海","singer":"周杰伦、Lara梁心颐","duration":255623,"product_from":"官方推荐歌词"}]}`)
		}
	}))
	defer server.Close()
	p := &Kugou{HTTP: &HTTP{Client: server.Client()}, SearchEndpoint: server.URL + "/search", SongEndpoint: server.URL + "/song"}
	hits, err := p.Search(context.Background(), SearchQuery{Title: "珊瑚海", Artist: "周杰伦"}, 5)
	if err != nil {
		t.Fatalf("err=%v", err)
	}
	if len(hits) != 1 || hits[0].SourceID != "136725046:7BA6681FA640C5A9C5D6AB45A0E8E3C8" {
		t.Fatalf("hits=%+v", hits)
	}
}
