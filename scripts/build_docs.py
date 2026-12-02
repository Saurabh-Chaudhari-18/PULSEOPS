#!/usr/bin/env python3
"""
Builds the PulseOps documentation site from docs/guide/*.md into one self-contained file,
docs/site/index.html, that opens straight from disk (no server, no internet, no packages).

    python scripts/build_docs.py            # build
    python scripts/build_docs.py --check    # build and fail on broken links or unlisted pages

The pages are plain Markdown, readable on GitHub as they are. Supported: headings, paragraphs,
nested lists, tables, fenced code (```lang title="file"), GitHub callouts (> [!NOTE], [!TIP],
[!IMPORTANT], [!WARNING], [!CAUTION]), links between pages (relative .md links, with #anchors),
<kbd>, and ":::cards" blocks (a list of links shown as cards). docs/guide/nav.json orders them.
"""

import argparse
import html
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GUIDE = os.path.join(ROOT, "docs", "guide")
OUT = os.path.join(ROOT, "docs", "site", "index.html")

CALLOUTS = {"NOTE": "Note", "TIP": "Tip", "IMPORTANT": "Important", "WARNING": "Warning", "CAUTION": "Caution"}


def slugify(text):
    """GitHub's heading anchors, so links work both on GitHub and in the site."""
    text = re.sub(r"<[^>]+>", "", text).strip().lower()
    text = re.sub(r"[^\w\- ]", "", text, flags=re.UNICODE)
    return text.replace(" ", "-")


def plain(text):
    text = re.sub(r"`([^`]*)`", r"\1", text)
    text = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", text)
    text = re.sub(r"[*_]{1,2}([^*_]+)[*_]{1,2}", r"\1", text)
    return re.sub(r"<[^>]+>", "", text)


class Page:
    def __init__(self, path, section):
        self.path = path                                  # relative to docs/guide, with .md
        self.id = path[:-3].replace(os.sep, "/")
        if self.id.endswith("/index"):
            self.id = self.id[:-6] or "index"
        self.section = section
        with open(os.path.join(GUIDE, path), encoding="utf-8") as f:
            self.source = f.read()
        m = re.search(r"^# (.+)$", self.source, re.M)
        self.title = plain(m.group(1)).strip() if m else self.id
        self.headings = []
        self.html = ""
        self.text = ""


class Renderer:
    def __init__(self, page, pages_by_path, problems):
        self.page = page
        self.pages_by_path = pages_by_path
        self.problems = problems
        self.used_ids = set()

    # ------------------------------------------------------------------------- links
    def resolve(self, href):
        if re.match(r"^[a-z]+:", href) or href.startswith("//"):
            return href, True
        if href.startswith("#"):
            return "#" + self.page.id + "--" + href[1:], False
        target, _, anchor = href.partition("#")
        base = os.path.dirname(self.page.path)
        path = os.path.normpath(os.path.join(base, target)).replace(os.sep, "/")
        page = self.pages_by_path.get(path)
        if page is None:
            self.problems.append("%s: link to missing page %s" % (self.page.path, href))
            return "#", False
        if anchor:
            if anchor not in {h["slug"] for h in page.headings} and page.headings:
                self.problems.append("%s: link to missing heading %s" % (self.page.path, href))
            return "#" + page.id + "--" + anchor, False
        return "#" + page.id, False

    # ------------------------------------------------------------------------ inline
    def inline(self, text, codes=None):
        codes = [] if codes is None else codes   # shared with link labels, which are rendered nested

        def keep_code(m):
            body = m.group(1) if m.group(1) is not None else m.group(2)
            codes.append("<code>" + html.escape(body) + "</code>")
            return "\x00%d\x00" % (len(codes) - 1)

        text = re.sub(r"``\s?(.+?)\s?``|`([^`]+)`", keep_code, text)
        links = []

        def link(label, href):
            url, external = self.resolve(href.strip())
            attrs = ' target="_blank" rel="noopener"' if external else ""
            links.append('<a href="%s"%s>%s</a>' % (html.escape(url, quote=True), attrs, label))
            return "\x01%d\x01" % (len(links) - 1)

        text = re.sub(r"\[([^\]]+)\]\(([^)\s]+)\)", lambda m: link(self.inline(m.group(1), codes), m.group(2)), text)
        text = re.sub(r"<(https?://[^>\s]+)>", lambda m: link(html.escape(m.group(1)), m.group(1)), text)
        text = html.escape(text, quote=False)
        text = re.sub(r"&lt;(/?)(kbd|br|sub|sup)&gt;", r"<\1\2>", text)
        text = re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", text)
        text = re.sub(r"(?<![*\w])\*(?!\s)(.+?)(?<!\s)\*(?![*\w])", r"<em>\1</em>", text)
        text = re.sub(r"\x01(\d+)\x01", lambda m: links[int(m.group(1))], text)
        text = re.sub(r"\x00(\d+)\x00", lambda m: codes[int(m.group(1))], text)
        return text

    # ------------------------------------------------------------------------ blocks
    def heading_id(self, text):
        base = slugify(text) or "section"
        slug, n = base, 1
        while slug in self.used_ids:
            slug = "%s-%d" % (base, n)
            n += 1
        self.used_ids.add(slug)
        return slug

    def blocks(self, lines, top=False):
        out, i = [], 0
        while i < len(lines):
            line = lines[i]
            stripped = line.strip()
            if not stripped:
                i += 1
                continue
            if stripped.startswith("```"):
                info = stripped[3:].strip()
                lang, title = (info.split(" ", 1) + [""])[:2]
                m = re.search(r'title="([^"]*)"', title)
                title = m.group(1) if m else ""
                indent = len(line) - len(line.lstrip())
                body, i = [], i + 1
                while i < len(lines) and not lines[i].strip().startswith("```"):
                    body.append(lines[i][indent:] if lines[i][:indent].strip() == "" else lines[i])
                    i += 1
                i += 1
                code = html.escape("\n".join(body))
                head = '<div class="code-title">%s</div>' % html.escape(title) if title else ""
                out.append('<div class="code">%s<pre data-lang="%s"><code>%s</code></pre>'
                           '<button class="copy" type="button" aria-label="Copy code">Copy</button></div>'
                           % (head, html.escape(lang), code))
                continue
            if stripped == ":::cards":
                items, i = [], i + 1
                while i < len(lines) and lines[i].strip() != ":::":
                    m = re.match(r"\s*-\s+\[([^\]]+)\]\(([^)]+)\)\s*(?:[—:-]\s*)?(.*)", lines[i])
                    if m:
                        url, _ = self.resolve(m.group(2))
                        items.append('<a class="card" href="%s"><span class="card-title">%s</span>'
                                     '<span class="card-text">%s</span></a>'
                                     % (html.escape(url), self.inline(m.group(1)), self.inline(m.group(3))))
                    i += 1
                i += 1
                out.append('<div class="cards">%s</div>' % "".join(items))
                continue
            m = re.match(r"^(#{1,4})\s+(.+?)\s*#*$", stripped)
            if m:
                level, text = len(m.group(1)), m.group(2)
                if level == 1 and top:
                    out.append("<h1>%s</h1>" % self.inline(text))
                else:
                    slug = self.heading_id(text)
                    if top and level in (2, 3):
                        self.page.headings.append({"slug": slug, "text": plain(text), "level": level})
                    out.append('<h%d id="%s--%s"><a class="anchor" href="#%s--%s" aria-hidden="true">#</a>%s</h%d>'
                               % (level, self.page.id, slug, self.page.id, slug, self.inline(text), level))
                i += 1
                continue
            if stripped.startswith("|") and i + 1 < len(lines) and re.match(r"^\s*\|?\s*:?-{3,}", lines[i + 1]):
                def cells(row):
                    row = row.strip().strip("|")
                    parts, cur, depth = [], "", 0
                    for ch in re.split(r"(\\\||\||`)", row):
                        if ch == "`":
                            depth ^= 1
                            cur += ch
                        elif ch == "|" and not depth:
                            parts.append(cur)
                            cur = ""
                        else:
                            cur += "|" if ch == "\\|" else ch
                    parts.append(cur)
                    return [p.strip() for p in parts]
                head = cells(lines[i])
                i += 2
                rows = []
                while i < len(lines) and lines[i].strip().startswith("|"):
                    rows.append(cells(lines[i]))
                    i += 1
                th = "".join("<th>%s</th>" % self.inline(c) for c in head)
                body = "".join("<tr>%s</tr>" % "".join("<td>%s</td>" % self.inline(c) for c in r) for r in rows)
                out.append('<div class="table"><table><thead><tr>%s</tr></thead><tbody>%s</tbody></table></div>'
                           % (th, body))
                continue
            if stripped.startswith(">"):
                quote = []
                while i < len(lines) and lines[i].strip().startswith(">"):
                    quote.append(re.sub(r"^\s*> ?", "", lines[i]))
                    i += 1
                m = re.match(r"^\[!(\w+)\]\s*(.*)$", quote[0].strip())
                if m and m.group(1).upper() in CALLOUTS:
                    kind = m.group(1).upper()
                    rest = ([m.group(2)] if m.group(2) else []) + quote[1:]
                    out.append('<div class="callout %s"><div class="callout-title">%s</div>%s</div>'
                               % (kind.lower(), CALLOUTS[kind], self.blocks(rest)))
                else:
                    out.append("<blockquote>%s</blockquote>" % self.blocks(quote))
                continue
            if re.match(r"^\s*([-*]|\d+\.)\s+", line):
                html_list, i = self.list_block(lines, i)
                out.append(html_list)
                continue
            if re.match(r"^-{3,}$", stripped):
                out.append("<hr>")
                i += 1
                continue
            if re.match(r"^<(div|svg|details|figure|table)\b", stripped):
                raw = []
                while i < len(lines) and lines[i].strip():
                    raw.append(lines[i])
                    i += 1
                out.append("\n".join(raw))
                continue
            para = []
            while i < len(lines) and lines[i].strip() and not self.starts_block(lines, i):
                para.append(lines[i].strip())
                i += 1
            out.append("<p>%s</p>" % self.inline(" ".join(para)))
        return "\n".join(out)

    @staticmethod
    def starts_block(lines, i):
        s = lines[i].strip()
        return bool(s.startswith("```") or s.startswith(">") or re.match(r"^#{1,4}\s", s)
                    or re.match(r"^([-*]|\d+\.)\s+", s) or s == ":::cards"
                    or (s.startswith("|") and i + 1 < len(lines) and re.match(r"^\s*\|?\s*:?-{3,}", lines[i + 1])))

    def list_block(self, lines, i):
        first = re.match(r"^(\s*)([-*]|\d+\.)\s+", lines[i])
        base = len(first.group(1))
        ordered = first.group(2)[0].isdigit()
        start = int(first.group(2)[:-1]) if ordered else 1
        items, loose = [], False
        while i < len(lines):
            m = re.match(r"^(\s*)([-*]|\d+\.)\s+(.*)$", lines[i])
            if not m or len(m.group(1)) != base or m.group(2)[0].isdigit() != ordered:
                break
            content_indent = len(m.group(1)) + len(m.group(2)) + 1
            body = [m.group(3)]
            i += 1
            while i < len(lines):
                nxt = lines[i]
                if not nxt.strip():
                    j = i + 1
                    while j < len(lines) and not lines[j].strip():
                        j += 1
                    if j < len(lines) and len(lines[j]) - len(lines[j].lstrip()) >= content_indent:
                        body.append("")
                        i += 1
                        loose = True
                        continue
                    if j < len(lines) and re.match(r"^(\s*)([-*]|\d+\.)\s+", lines[j]) \
                            and len(lines[j]) - len(lines[j].lstrip()) == base:
                        loose = True
                    break
                indent = len(nxt) - len(nxt.lstrip())
                if indent >= content_indent:
                    body.append(nxt[content_indent:])
                elif indent > base and not re.match(r"^\s*([-*]|\d+\.)\s+", nxt):
                    body.append(nxt.strip())
                elif re.match(r"^\s*([-*]|\d+\.)\s+", nxt) and indent > base:
                    body.append(nxt[min(indent, content_indent):])
                else:
                    if not re.match(r"^\s*([-*]|\d+\.)\s+", nxt) and not self.starts_block(lines, i):
                        body.append(nxt.strip())   # lazy continuation
                    else:
                        break
                i += 1
            while i < len(lines) and not lines[i].strip():
                j = i + 1
                if j < len(lines) and re.match(r"^(\s*)([-*]|\d+\.)\s+", lines[j]) \
                        and len(lines[j]) - len(lines[j].lstrip()) == base:
                    i = j
                    break
                break
            items.append(body)
        rendered = []
        for body in items:
            inner = self.blocks(body)
            if not loose and inner.startswith("<p>") and inner.count("<p>") == 1:
                inner = inner.replace("<p>", "", 1).replace("</p>", "", 1)
            rendered.append("<li>%s</li>" % inner)
        tag = "ol" if ordered else "ul"
        start_attr = ' start="%d"' % start if ordered and start != 1 else ""
        return "<%s%s>%s</%s>" % (tag, start_attr, "".join(rendered), tag), i


def load_nav():
    with open(os.path.join(GUIDE, "nav.json"), encoding="utf-8") as f:
        return json.load(f)


def build(check=False):
    nav = load_nav()
    pages, problems = [], []
    for section in nav:
        for path in section["pages"]:
            pages.append(Page(path, section["title"]))
    by_path = {p.path.replace(os.sep, "/"): p for p in pages}

    listed = set(by_path)
    for dirpath, _, files in os.walk(GUIDE):
        for name in files:
            if name.endswith(".md"):
                rel = os.path.relpath(os.path.join(dirpath, name), GUIDE).replace(os.sep, "/")
                if rel not in listed:
                    problems.append("%s is not listed in nav.json" % rel)

    # headings first (links may point at headings of pages rendered later)
    for p in pages:
        Renderer(p, by_path, []).blocks(p.source.splitlines(), top=True)
    for p in pages:
        headings = p.headings
        p.headings = []
        p.html = Renderer(p, by_path, problems).blocks(p.source.splitlines(), top=True)
        if not p.headings:
            p.headings = headings
        body = re.sub(r"```.*?```", " ", p.source, flags=re.S)
        body = re.sub(r"^\s*:::\w*\s*$|\[!(?:NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]|<[^>]+>|^\s*([-*]|\d+\.)\s+|-{3,}",
                      " ", body, flags=re.M)
        body = re.sub(r"(?:\s*(?:✓|—|:-:|---|:--)\s*){2,}", " ", body)   # table tick and dash columns
        p.text = re.sub(r"\s+", " ", plain(re.sub(r"[#>|*`]", " ", body))).strip()

    order = [p.id for p in pages]
    sections = []
    for section in nav:
        sections.append({"title": section["title"],
                         "pages": [{"id": by_path[x].id, "title": by_path[x].title} for x in section["pages"]]})
    articles = []
    for n, p in enumerate(pages):
        prev_p = pages[n - 1] if n > 0 else None
        next_p = pages[n + 1] if n + 1 < len(pages) else None
        pager = '<nav class="pager">%s%s</nav>' % (
            '<a class="prev" href="#%s"><span>Previous</span>%s</a>' % (prev_p.id, html.escape(prev_p.title)) if prev_p else "<span></span>",
            '<a class="next" href="#%s"><span>Next</span>%s</a>' % (next_p.id, html.escape(next_p.title)) if next_p else "")
        crumb = '<div class="crumb">%s</div>' % html.escape(p.section)
        source = '<p class="source">Source: <code>docs/guide/%s</code></p>' % html.escape(p.path)
        articles.append('<article class="page" id="%s" hidden data-title="%s">%s%s%s%s</article>'
                        % (p.id, html.escape(p.title), crumb, p.html, pager, source))
    index = [{"id": p.id, "t": p.title, "s": p.section,
              "h": [[p.id + "--" + h["slug"], h["text"]] for h in p.headings], "x": p.text[:20000]}
             for p in pages]
    with open(os.path.join(ROOT, "scripts", "docs_template.html"), encoding="utf-8") as f:
        template = f.read()
    out = (template
           .replace("/*NAV*/[]", json.dumps(sections, ensure_ascii=False))
           .replace("/*INDEX*/[]", json.dumps(index, ensure_ascii=False).replace("</", "<\\/"))
           .replace("/*ORDER*/[]", json.dumps(order))
           .replace("<!--ARTICLES-->", "\n".join(articles)))
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        f.write(out)
    words = sum(len(p.text.split()) for p in pages)
    print("Built %s: %d pages, %d words, %d KB" % (os.path.relpath(OUT, ROOT), len(pages), words, len(out) // 1024))
    for problem in problems:
        print("  problem: " + problem)
    if check and problems:
        sys.exit(1)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__.strip().splitlines()[0])
    parser.add_argument("--check", action="store_true", help="fail on broken links or pages missing from nav.json")
    build(parser.parse_args().check)
