"""Check that every knowledge entry text appears verbatim in its official source

Fetches each card's source_url, extracts the text of the HTML page or PDF, saves it under
knowledge/raw/ for manual review, and reports VERIFIED, MISSING or UNREACHABLE per card;
cards marked source_check=manual are not fetched and report MANUAL; exits with 1 when any
card is MISSING
"""

from __future__ import annotations

import sys
import unicodedata
from html.parser import HTMLParser
from io import BytesIO
from pathlib import Path

import httpx
from pypdf import PdfReader
from pypdf.errors import PyPdfError

EVALUATION_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(EVALUATION_DIR.parent))

from omitless_agent.retrieval.knowledge import (  # noqa: E402
    KNOWLEDGE_DIR,
    MANUAL_SOURCE_CHECK,
    load_documents,
)

RAW_DIR = KNOWLEDGE_DIR / "raw"
TIMEOUT_SECONDS = 20.0
# 部分官方站点拒绝非浏览器请求头，用常见浏览器标识抓取公开页面
USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/126.0 Safari/537.36"
)
VERIFIED, MISSING, UNREACHABLE, MANUAL = "VERIFIED", "MISSING", "UNREACHABLE", "MANUAL"


def normalize(text: str) -> str:
    """NFKC-normalize and drop all whitespace, so line breaks and PDF spacing never matter"""
    return "".join(unicodedata.normalize("NFKC", text).split())


class _TextExtractor(HTMLParser):
    """Collect page text, skipping script, style and other non-content tags"""

    SKIPPED_TAGS = {"script", "style", "noscript", "template"}

    def __init__(self) -> None:
        super().__init__()
        self.parts: list[str] = []
        self.skipped_depth = 0

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        """Enter a skipped tag"""
        if tag in self.SKIPPED_TAGS:
            self.skipped_depth += 1

    def handle_endtag(self, tag: str) -> None:
        """Leave a skipped tag"""
        if tag in self.SKIPPED_TAGS and self.skipped_depth:
            self.skipped_depth -= 1

    def handle_data(self, data: str) -> None:
        """Keep text outside skipped tags"""
        if not self.skipped_depth and data.strip():
            self.parts.append(data.strip())


def html_text(html: str) -> str:
    """Extract the visible text of an HTML document, one text node per line"""
    parser = _TextExtractor()
    parser.feed(html)
    parser.close()
    return "\n".join(parser.parts)


def decode_html(content: bytes, declared: str | None) -> str:
    """Decode with the declared charset, else UTF-8, falling back to GB18030

    Many Chinese government pages omit the charset header and are encoded in GBK
    """
    if declared:
        return content.decode(declared, errors="replace")
    try:
        return content.decode("utf-8")
    except UnicodeDecodeError:
        return content.decode("gb18030", errors="replace")


def is_readable_chinese(text: str) -> bool:
    """Whether most non-ASCII characters are CJK ideographs or CJK punctuation

    PDFs whose fonts lack a Unicode mapping extract to characters from unrelated scripts
    """
    non_ascii = [char for char in text if ord(char) > 0x7F and not char.isspace()]
    cjk = [
        char for char in non_ascii
        if "一" <= char <= "鿿" or "　" <= char <= "〿" or "＀" <= char <= "￯"
    ]
    return bool(non_ascii) and len(cjk) * 2 > len(non_ascii)


def pdf_text(content: bytes) -> str:
    """Extract the text layer of every PDF page

    Scanned PDFs and PDFs whose text layer decodes to unrelated scripts yield an empty
    string, so the card is reported for manual review instead of as missing text
    """
    reader = PdfReader(BytesIO(content))
    text = "\n".join(page.extract_text() or "" for page in reader.pages)
    return text if is_readable_chinese(text) else ""


def missing_entries(entries: list[dict], source_text: str) -> list[str]:
    """Return ids of entries whose normalized text is not inside the normalized source"""
    haystack = normalize(source_text)
    return [entry["id"] for entry in entries if normalize(entry["text"]) not in haystack]


def card_status(entries: list[dict], source_text: str | None) -> tuple[str, list[str]]:
    """Classify one card; no text at all means the source needs manual review"""
    if source_text is None or not normalize(source_text):
        return UNREACHABLE, []
    missing = missing_entries(entries, source_text)
    return (MISSING if missing else VERIFIED), missing


def fetch_text(client: httpx.Client, url: str) -> str:
    """Download a source and return its text

    Raises:
        httpx.HTTPError: If the request fails or returns a non-2xx status
    """
    response = client.get(url)
    response.raise_for_status()
    content_type = response.headers.get("content-type", "").lower()
    if "pdf" in content_type or url.lower().endswith(".pdf"):
        return pdf_text(response.content)
    return html_text(decode_html(response.content, response.charset_encoding))


def main() -> int:
    """Check every card, save fetched texts and print one line per card"""
    RAW_DIR.mkdir(exist_ok=True)
    has_missing = False
    with httpx.Client(
        follow_redirects=True, timeout=TIMEOUT_SECONDS, headers={"User-Agent": USER_AGENT},
    ) as client:
        for document in load_documents():
            metadata = document.metadata
            if metadata.get("source_check") == MANUAL_SOURCE_CHECK:
                print(f"{MANUAL:<12} {document.path.name} 已标记人工核对，未抓取", flush=True)
                continue
            detail = ""
            try:
                text: str | None = fetch_text(client, metadata["source_url"])
            except (httpx.HTTPError, PyPdfError, LookupError) as error:
                text, detail = None, f"{type(error).__name__}: {error}"
            if text is not None:
                (RAW_DIR / f"{metadata['id']}.txt").write_text(
                    text, encoding="utf-8", newline="\n",
                )
            status, missing = card_status(metadata["entries"], text)
            if status == UNREACHABLE and not detail:
                detail = "未提取到正文，需人工核对"
            if missing:
                has_missing = True
                detail = f"missing={','.join(missing)}"
            print(f"{status:<12} {document.path.name} {detail}".rstrip(), flush=True)
    return 1 if has_missing else 0


if __name__ == "__main__":
    sys.exit(main())
