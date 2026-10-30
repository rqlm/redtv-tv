import re

HTML_TAG = re.compile(r"<[^>]*>")
NUMERIC_ENTITY = re.compile(r"&#(\d+);", re.ASCII)
RESIDUAL_ENTITY = re.compile(r"&[#A-Za-z][A-Za-z0-9]*;", re.ASCII)
TRAILING_YEAR = re.compile(r"\s*[(（]?\d{4}[)）]?$", re.ASCII)
NAMED_ENTITIES = [("&quot;", '"'), ("&amp;", "&"), ("&lt;", "<"),
                  ("&gt;", ">"), ("&apos;", "'"), ("&nbsp;", " ")]
EFFECTIVE = re.compile(r"[\u4e00-\u9fff0-9a-zA-Z]+")

FIT_LINE = 0.85
REJECT_LINE = 0.25
DESC_MIN_CHARS = 30
MOD1_MAX_CHARS = 384


def take_utf16(s: str, n: int) -> str:
    """Kotlin 的 String.take(n) 数的是 UTF-16 code unit，不是码点。"""
    raw = s.encode("utf-16-le", "surrogatepass")[: n * 2]
    return raw.decode("utf-16-le", "ignore")


def _entity(m):
    cp = int(m.group(1))
    if 1 <= cp <= 0xFFFF and not 0xD800 <= cp <= 0xDFFF:
        return chr(cp)
    return " "


def effective_chars(text: str) -> int:
    return sum(len(m.group(0)) for m in EFFECTIVE.finditer(text))


def clean(title: str, raw: str, max_chars: int, strip_title: bool) -> tuple[str, int]:
    text = take_utf16(raw or "", max_chars)
    text = HTML_TAG.sub("", text)
    text = NUMERIC_ENTITY.sub(_entity, text)
    for k, v in NAMED_ENTITIES:
        text = text.replace(k, v)
    text = RESIDUAL_ENTITY.sub(" ", text)
    text = HTML_TAG.sub("", text)
    if strip_title:
        raise NotImplementedError("剥片名只在 Kotlin 侧保留；训练数据没有题名")
    text = TRAILING_YEAR.sub("", text.rstrip())
    return text, effective_chars(text)


def tri_state(fit: float) -> int:
    if fit >= FIT_LINE:
        return 1
    if fit <= REJECT_LINE:
        return 0
    return 2
