import hashlib
import time
import uuid
from urllib.parse import urlsplit

from bs4 import BeautifulSoup

from .parser import BLOCK_MARKERS, LIST_URL, SourceBlocked, SourceError, parse_detail, parse_list
from .storage import now
from .http import IncompleteMedia, PayloadTooLarge, RunBudgetReached
from .publisher import PublishError


RUN_MEDIA_BYTES = 64_000_000
FILE_MEDIA_BYTES = 8_000_000
# Article IDs are numeric. This optional cursor prefix means the head is still untried.
UNATTEMPTED_HEAD = 'UNATTEMPTED_HEAD'


def collect_listing(client, max_pages=20):
    articles, seen_pages = {}, set()
    page, last_page, fields = 1, 1, None
    while page <= last_page:
        if page > max_pages:
            raise SourceError('Page limit reached; increase only after inspecting board size')
        html, _ = client.html(LIST_URL, fields)
        listing = parse_list(html)
        signature = tuple(sorted(listing['articles']))
        if signature in seen_pages:
            raise SourceError('Pagination repeated a page; refusing incomplete listing')
        seen_pages.add(signature)
        articles.update(listing['articles'])
        last_page = max(last_page, listing['pages'])
        fields = {**listing['fields'], 'page': str(page + 1)}
        page += 1
    return articles, len(seen_pages)


def collect_media(record, client, store, budget, max_media=8):
    attachments = {item['url'] for item in record['attachments']}
    blocked = set()
    urls = sorted(set(record['images'] + [a['url'] for a in record['attachments']]))
    if len(urls) > max_media:
        record['reviewReasons'].append('MEDIA_LIMIT')
    for url in urls[:max_media]:
        if urlsplit(url).hostname != 'job.konkuk.ac.kr':
            record['media'].append({'url': url, 'status': 'EXTERNAL_NOT_FETCHED'})
            continue
        remaining = RUN_MEDIA_BYTES - budget['bytes']
        if remaining <= 0:
            raise RunBudgetReached('MEDIA_BUDGET')
        try:
            raw, mime = client.fetch(url, limit=min(FILE_MEDIA_BYTES, remaining), media=True)
        except IncompleteMedia as exc:
            budget['bytes'] += exc.bytes_read
            raise
        except PayloadTooLarge as exc:
            budget['bytes'] += exc.bytes_read
            if remaining < FILE_MEDIA_BYTES:
                raise RunBudgetReached('MEDIA_BUDGET') from exc
            record['reviewReasons'].append('MEDIA_SIZE_LIMIT')
            record['media'].append({'url': url, 'status': 'SIZE_UNVERIFIED' if exc.size_unverified else 'TOO_LARGE'})
            continue
        # The board labels real JPG attachments application/x-msdownload. Use signatures.
        budget['bytes'] += len(raw)
        detected = media_type(raw)
        if any(marker in raw[:64_000].decode('utf-8', errors='replace').lower() for marker in BLOCK_MARKERS):
            raise SourceBlocked('Source returned a block page for media')
        if mime in ('text/html', 'application/xhtml+xml') or raw.lstrip().lower().startswith((b'<!doctype html', b'<html')):
            if url in attachments and is_filtered_attachment(raw):
                blocked.add(url)
                record['media'].append({'url': url, 'status': 'SOURCE_FILTERED'})
                continue
            raise SourceError('Unexpected media response; original record retained')
        if detected is None:
            record['reviewReasons'].append('UNSUPPORTED_MEDIA')
            record['media'].append({'url': url, 'status': 'UNSUPPORTED',
                                    'sha256': hashlib.sha256(raw).hexdigest()})
            continue
        key = store.blob(raw)
        record['media'].append({'url': url, 'status': 'DOWNLOADED', 'mime': detected,
                                'sha256': hashlib.sha256(raw).hexdigest(),
                                'bytes': len(raw), 'blobKey': key})
    if blocked:
        record['attachments'] = [item for item in record['attachments'] if item['url'] not in blocked]
        for field in ('images', 'externalLinks'):
            record[field] = [link for link in record[field] if link not in blocked]
        if not (record['bodyText'].strip() or record['images'] or record['attachments']):
            raise SourceError('No usable content after excluding filtered attachments')
        record['reviewReasons'].append('ATTACHMENT_SOURCE_FILTERED')
    record['reviewReasons'] = sorted(set(record['reviewReasons']))


def is_filtered_attachment(raw):
    text = BeautifulSoup(raw[:64_000], 'html.parser').get_text(' ', strip=True)
    return 'Smart X Filter' in text and '개인정보가 포함' in text


def media_type(raw):
    for signature, mime in ((b'\xff\xd8\xff', 'image/jpeg'), (b'\x89PNG\r\n\x1a\n', 'image/png'),
                            (b'GIF87a', 'image/gif'), (b'GIF89a', 'image/gif'),
                            (b'%PDF-', 'application/pdf'), (b'PK\x03\x04', 'application/zip'),
                            (b'\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1', 'application/x-cfb')):
        if raw.startswith(signature):
            return mime
    if raw.startswith(b'RIFF') and raw[8:12] == b'WEBP':
        return 'image/webp'
    return None


def run(client, store, max_articles=20, max_pages=20, seconds=480, publisher=None, student=False):
    if not 1 <= max_articles <= 100 or not 1 <= max_pages <= 100 or seconds <= 0:
        raise ValueError('Invalid crawl limits')
    started = time.monotonic()
    client.deadline = started + seconds
    if publisher:
        publisher.deadline = client.deadline
    summary = {'runId': uuid.uuid4().hex, 'startedAt': now(), 'status': 'RUNNING',
               'board': 'student' if student else 'job', 'discovered': 0, 'processed': 0, 'created': 0, 'updated': 0, 'unchanged': 0,
               'articleErrors': [], 'publicationErrors': [], 'deferred': 0,
               'published': 0, 'publicationResults': {}}
    budget = {'bytes': 0}
    try:
        client.load_robots()
        if student:
            from .student import student_listing
            articles, pages = student_listing(client, store=store), 1
        else:
            articles, pages = collect_listing(client, max_pages)
        summary.update(discovered=len(articles), pages=pages)
        # Oldest or unseen first, so a capped recurring run eventually revisits every post.
        states = store.read_priority_states(articles, publisher is not None)
        failures = {article_id: state.get('failure') for article_id, state in states.items()}
        def priority(article_id):
            failure = failures[article_id]
            meta = states[article_id].get('metadata')
            receipt = states[article_id].get('receipt')
            pending = publisher is not None and (not receipt or not meta or receipt.get('destination') != publisher.url
                                                or receipt['sourceVersion'] != meta['version'])
            # A fresh failure goes behind other repairs that are already overdue.
            return (bool(failure), failure['nextRetryAt'] if failure else '', 0 if pending else 1,
                    meta['lastSeenAt'] if meta else '', -int(article_id))
        due_by = now()
        eligible = [i for i in articles if not failures[i] or failures[i]['nextRetryAt'] <= due_by]
        summary['deferred'] = len(articles) - len(eligible)
        previous = store.get_pending()
        eligible_set = set(eligible)
        previous_ids = previous[1:] if previous[:1] == [UNATTEMPTED_HEAD] else previous
        resume = [i for i in previous_ids if i in eligible_set]
        ids = resume + sorted(eligible_set.difference(resume), key=priority)
        batch = ids[:max_articles]
        pending = resume[max_articles:]
        displaced = None
        if len(ids) > max_articles and batch[-1] not in resume and not any(failures[i] for i in batch):
            retry = next((i for i in ids[max_articles:] if failures[i]), None)
            if retry is not None:
                if max_articles == 1:
                    displaced = batch[0]
                    pending.append(displaced)
                batch[-1] = retry
        try:
            for index, article_id in enumerate(batch):
                try:
                    if time.monotonic() >= client.deadline:
                        raise RunBudgetReached('TIME_BUDGET')
                    old = store.get(article_id)
                    html, raw = client.html(articles[article_id])
                    record = parse_detail(html, article_id, student=student)
                    if not student:
                        collect_media(record, client, store, budget)
                except SourceBlocked:
                    raise
                except SourceError as exc:
                    summary['articleErrors'].append({'articleId': article_id, 'error': str(exc)})
                    store.record_failure(article_id, 'source', exc)
                    continue
                result, saved = store.save_snapshot(record, raw, old)
                summary[result] += 1
                summary['processed'] += 1
                if publisher:
                    try:
                        receipt = publisher.publish(record, saved, store)
                    except PublishError as exc:
                        if exc.fatal:
                            raise
                        store.record_failure(article_id, 'publication', exc)
                        summary['publicationErrors'].append({'articleId': article_id, 'error': str(exc)})
                        continue
                    summary['published'] += 1
                    status = receipt['status']
                    summary['publicationResults'][status] = summary['publicationResults'].get(status, 0) + 1
                store.clear_failure(article_id)
        except RunBudgetReached as exc:
            summary['stopReason'] = str(exc)
            pending = batch[index:] + pending
            if index == 0 and previous[:1] == pending[:1]:
                stalled = pending.pop(0)
                error = f'Resumed article {stalled} exhausted a fresh run budget again'
                store.record_failure(stalled, 'budget', error)
                summary['articleErrors'].append({'articleId': stalled, 'error': error})
        # Only a previously attempted head can exhaust its budget a second time.
        cursor = [UNATTEMPTED_HEAD, *pending] if displaced is not None and pending[:1] == [displaced] else pending
        if previous != cursor:
            store.save_pending(previous, cursor)
        if pending:
            summary.update(nextArticleId=pending[0], pendingCount=len(pending))
        if summary['articleErrors'] or summary['publicationErrors']:
            raise SourceError('Some articles failed; healthy articles completed; see run report')
        summary['status'] = 'SUCCESS'
    except Exception as exc:
        summary.update(status='FAILED', errorType=type(exc).__name__, error=str(exc))
        raise
    finally:
        summary.update(mediaBytes=budget['bytes'], remaining=summary['discovered'] - summary['processed'])
        summary['finishedAt'] = now()
        store.save_run(summary)
    return summary
