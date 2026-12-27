"""Render the hosted guide with the same navigation as the homepage. The offline build stays independent."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
docs=root/'docs'
home=(docs/'index.html').read_text(encoding='utf8')
page=(root/'dist/Hostia-Guide.html').read_text(encoding='utf8')
(docs/'Hostia-Guide.html').write_bytes((root/'dist/Hostia-Guide.html').read_bytes())
def part(tag):
    return re.search(f'<{tag}>.*?</{tag}>',home,re.S)[0].replace('href="#','href="./#')
links=home[home.index('<link rel="icon"'):home.index('</head>')]
header=part("header").replace(' class="home-link" aria-current="page"','').replace('href="guide.html"','href="guide.html" aria-current="page"')
offline=re.search(r'https://github.com/eddolo/hostia/releases/download/v[0-9.]+/Hostia-Guide-[0-9.]+\.html(?=")',home)[0]
page=page.replace('</head><body>',links+'</head><body>'+header+'<main>').replace('<h1>',f'<a href="Hostia-Guide.html" download>Download the offline guide ↓</a> · <a href="{offline}">Original hub guide</a><h1>',1)
topics="""<script>
function openTopic(){
    let topic = document.getElementById(location.hash.slice(1));
    if (!location.hash && new URLSearchParams(location.search).get("topic") === "temporary-link") {
        topic = document.querySelector('details[data-tags*="quick tunnel"]');
    }
    if (!topic) return;
    if (topic.tagName === "DETAILS") topic.open = true;
    topic.scrollIntoView();
}
window.addEventListener("hashchange", openTopic);
openTopic();
</script>"""
page=page.replace('</body>','</main>'+part("footer")+topics+'</body>')
(docs/'guide.html').write_text(page,encoding='utf8',newline='\n')
