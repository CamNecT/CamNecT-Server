import time
from http.client import HTTPException, IncompleteRead
from http.cookiejar import CookieJar
from urllib.error import HTTPError
from urllib.parse import quote, urlencode, urlsplit, urlunsplit
from urllib.request import HTTPRedirectHandler, HTTPCookieProcessor, Request, build_opener
from urllib.robotparser import RobotFileParser

from .parser import BASE, SourceBlocked, SourceError

USER_AGENT = 'CamNecT-ActivityCrawler/0.1 (+https://github.com/CamNecT/CamNecT-Server)'


class RunBudgetReached(Exception):
    """A local run limit reached before completing the current article."""


class IncompleteMedia(SourceError):
    def __init__(self, bytes_read):
        super().__init__('Incomplete media response')
        self.bytes_read = bytes_read


class PayloadTooLarge(SourceError):
    def __init__(self, bytes_read=0, size_unverified=False):
        super().__init__('Source response exceeds size limit')
        self.bytes_read = bytes_read
        self.size_unverified = size_unverified


def read_media_body(response, limit):
    # A single read(limit) can consume part of a chunk and raise before returning it.
    data = bytearray()
    try:
        while len(data) < limit:
            chunk = response.read1(min(65536, limit - len(data)))
            if not chunk:
                break
            data.extend(chunk)
    except (HTTPException, OSError) as exc:
        raise IncompleteMedia(len(data)) from exc
    return bytes(data)


def source_url(url, host="job.konkuk.ac.kr"):
    p = urlsplit(url)
    if p.scheme != 'https' or p.netloc != host or p.username or p.password:
        raise SourceError('Fetch outside the HTTPS source host is forbidden')
    return urlunsplit((p.scheme, p.netloc, quote(p.path, safe='/%'), quote(p.query, safe='=&%+'), ''))


class SourceRedirect(HTTPRedirectHandler):
    def __init__(self, host="job.konkuk.ac.kr"):
        self.host = host

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return super().redirect_request(req, fp, code, msg, headers, source_url(newurl, self.host))


class HttpClient:
    def __init__(self, delay=2.5, timeout=20, opener=None, host="job.konkuk.ac.kr"):
        if host not in ("job.konkuk.ac.kr", "www.konkuk.ac.kr"):
            raise ValueError("Unknown school host")
        self.host = host
        if delay < 2:
            raise ValueError('Minimum source request interval is 2 seconds')
        self.delay, self.timeout, self.last_request = delay, timeout, 0
        self.opener = opener or build_opener(SourceRedirect(host), HTTPCookieProcessor(CookieJar()))
        self.robots = None
        self.deadline = None

    def load_robots(self):
        raw, _ = self.fetch(f'https://{self.host}/robots.txt', limit=64_000)
        robots = RobotFileParser()
        robots.parse(raw.decode('utf-8-sig').splitlines())
        self.robots = robots

    def fetch(self, url, fields=None, limit=2_000_000, *, media=False):
        url = source_url(url, self.host)
        if self.robots and not self.robots.can_fetch(USER_AGENT, url):
            raise SourceError('robots.txt disallows this path')
        for attempt in range(3):
            if self.deadline and time.monotonic() + self.timeout + self.delay >= self.deadline:
                if attempt:
                    raise SourceError('Source request failed; no time to retry') from last_error
                raise RunBudgetReached('TIME_BUDGET')
            time.sleep(max(0, self.delay - (time.monotonic() - self.last_request)))
            self.last_request = time.monotonic()
            request = Request(url, data=urlencode(fields).encode() if fields is not None else None,
                              headers={'User-Agent': USER_AGENT, 'Accept-Encoding': 'identity'})
            try:
                with self.opener.open(request, timeout=self.timeout) as response:
                    source_url(response.url, self.host)
                    header = response.headers.get('Content-Length', '')
                    try:
                        length = int(header) if header.isascii() and header.isdecimal() else None
                    except ValueError as exc:
                        raise SourceError('Invalid source Content-Length') from exc
                    if length is not None and length > limit:
                        raise PayloadTooLarge()
                    # Media shares a hard byte cap across the run, including rejected files.
                    data = read_media_body(response, limit) if media else response.read(limit + 1)
                    if length is not None and len(data) < length:
                        if media:
                            raise IncompleteMedia(len(data))
                        raise IncompleteRead(data, length - len(data))
                    if media and len(data) == limit and length is None:
                        raise PayloadTooLarge(len(data), size_unverified=True)
                    if len(data) > limit:
                        raise PayloadTooLarge(len(data))
                    return data, response.headers.get_content_type()
            except HTTPError as exc:
                if exc.code in (401, 403, 429):
                    raise SourceBlocked(f'Source denied/rate-limited request ({exc.code})') from exc
                if exc.code < 500 or attempt == 2:
                    raise SourceError(f'Source HTTP error {exc.code}') from exc
                last_error = exc
            except (HTTPException, OSError) as exc:
                if attempt == 2:
                    raise SourceError('Source connection failed after retries') from exc
                last_error = exc
            time.sleep(2 ** (attempt + 1))
        raise SourceError('No response')

    def html(self, url, fields=None):
        raw, mime = self.fetch(url, fields)
        if mime not in ('text/html', 'application/xhtml+xml'):
            raise SourceError('Expected HTML')
        try:
            html = raw.decode('utf-8-sig')
        except UnicodeDecodeError as exc:
            raise SourceError('Invalid UTF-8 in source HTML') from exc
        return html, raw
