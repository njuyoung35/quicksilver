(ns qs.pages
  "Server-rendered HTML: the landing page, a space index, and one rendered page."
  (:require [clojure.string :as str]))

(defn- esc [value]
  (-> (str value)
      (str/replace "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")
      (str/replace "\"" "&quot;")))

(defn- markdown->html [source]
  (if-let [render (.-__QS_RENDER__ js/globalThis)]
    (render source)
    (str "<pre>" (esc source) "</pre>")))

(defn- enc [segment]
  (js/encodeURIComponent segment))

(defn- page-href [space-name rel]
  (str "/spaces/" (enc space-name) "/"
       (str/join "/" (map enc (str/split rel #"/")))))

(defn- layout [title body]
  (str "<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\">"
       "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
       "<title>" (esc title) " · quicksilver</title><style>:root{color-scheme:light dark}"
       "body{font-family:system-ui,-apple-system,\"Segoe UI\",\"Noto Sans KR\",sans-serif;"
       "max-width:820px;margin:40px auto;padding:0 20px;line-height:1.7;color:#0f172a}"
       "@media (prefers-color-scheme:dark){body{background:#0b0f17;color:#e5ecff}"
       "a{color:#8fb0ff}code{background:#1b2436}.meta{color:#8b9ab8}"
       "article blockquote{border-color:#2a3855}article th,article td{border-color:#2a3855}}"
       "a{color:#2f5be0;text-decoration:none}a:hover{text-decoration:underline}"
       "code{background:#eef2ff;padding:1px 5px;border-radius:4px;font-size:.92em}"
       "pre{background:#0f172a;color:#dbe7ff;padding:14px 16px;border-radius:10px;overflow:auto}"
       "pre code{background:none;padding:0;color:inherit}"
       "h1{font-size:24px;line-height:1.3}h2{font-size:18px;margin-top:28px}"
       "article blockquote{margin:12px 0;padding:4px 14px;border-left:3px solid #c9d6f2;color:#475569}"
       "article table{border-collapse:collapse}article th,article td{border:1px solid #dbe4f5;padding:6px 10px}"
       ".meta{color:#64748b;font-size:13px}.byline{font-size:13px;color:#475569}"
       ".list{list-style:none;padding:0}.list li{padding:5px 0;border-bottom:1px solid rgba(127,150,200,.18)}"
       ".back{display:inline-block;margin-bottom:14px;font-size:14px}"
       "footer{margin-top:40px;font-size:12.5px;color:#8b9ab8}"
       "</style></head><body>" body "</body></html>"))

(defn home [cfg spaces]
  (layout
   "quicksilver"
   (str "<h1>quicksilver</h1>"
        "<p class=\"meta\">spaces server · root <code>" (esc (:root cfg)) "</code></p>"
        "<h2>spaces</h2><ul class=\"list\">"
        (str/join ""
                  (map (fn [space]
                         (str "<li><a href=\"/spaces/" (enc (:name space)) "\">" (esc (:name space)) "</a>"
                              " <code>" (esc (:path space)) "</code></li>"))
                       spaces))
        "</ul>"
        "<h2>API</h2><ul class=\"list\">"
        "<li><a href=\"/api/health\">/api/health</a></li>"
        "<li><a href=\"/api/spaces\">/api/spaces</a></li>"
        "<li><a href=\"/api/spaces/docs/pages\">/api/spaces/docs/pages</a></li>"
        "<li><a href=\"/api/discovery\">/api/discovery</a></li>"
        "</ul>"
        "<footer>quicksilver · ClojureScript on nbb · docs space hosted in place</footer>")))

(defn space-index [space pages]
  (layout
   (:name space)
   (str "<a class=\"back\" href=\"/\">← all spaces</a>"
        "<h1>" (esc (:name space)) "</h1>"
        "<p class=\"meta\"><code>" (esc (:path space)) "</code> · " (count pages) " pages</p>"
        "<ul class=\"list\">"
        (str/join ""
                  (map (fn [rel]
                         (str "<li><a href=\"" (page-href (:name space) rel) "\">" (esc rel) "</a></li>"))
                       pages))
        "</ul>")))

(defn doc-page [space-name page]
  (let [frontmatter (:frontmatter page)
        title (or (:title frontmatter) (:path page))
        author (:author frontmatter)]
    (layout
     title
     (str "<a class=\"back\" href=\"/spaces/" (enc space-name) "\">← " (esc space-name) "</a>"
          "<h1>" (esc title) "</h1>"
          (when author
            (str "<p class=\"byline\">author: <strong>" (esc author) "</strong>"
                 (when (:updated frontmatter)
                   (str " · updated " (esc (:updated frontmatter))))
                 "</p>"))
          "<article>" (markdown->html (:body page)) "</article>"
          "<footer>page <code>" (esc (:path page)) "</code> · space <code>" (esc space-name) "</code></footer>"))))
