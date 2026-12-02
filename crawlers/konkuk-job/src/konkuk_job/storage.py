import hashlib
import json
import sqlite3
import time
import uuid
from datetime import datetime, timezone, timedelta
from pathlib import Path

from .parser import SOURCE, content_hash


def now():
    return datetime.now(timezone.utc).isoformat()


def encode(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, indent=2).encode('utf-8')


def receipt_revision(receipt):
    return receipt.get('revision', int(receipt['sourceVersion']) * 1000 + 1)


class Store:
    def read_priority_states(self, ids, include_receipts):
        return {article_id: {'failure': self.get_failure(article_id), 'metadata': self.get(article_id),
                             'receipt': self.get_publication(article_id) if include_receipts else None}
                for article_id in ids}

    def record_failure(self, article_id, phase, error):
        previous = self.get_failure(article_id) or {}
        attempts = min(int(previous.get('attempts', 0)) + 1, 32)
        retry = datetime.now(timezone.utc) + timedelta(hours=min(24, 6 * 2 ** min(attempts - 1, 2)))
        self.put_failure(article_id, {'attempts': attempts, 'phase': phase,
                                     'error': str(error)[:300], 'nextRetryAt': retry.isoformat()})

    def save(self, record, raw_html, expected_meta=None):
        old = self.get(record['articleId'])
        if expected_meta is not None and old != expected_meta:
            raise RuntimeError('Source changed before save; inspect before retrying')
        outcome, _ = self.save_snapshot(record, raw_html, old)
        return outcome

    def save_snapshot(self, record, raw_html, old):
        digest, timestamp = content_hash(record), now()
        changed = old is None or old['contentHash'] != digest
        version = int(old['version']) + int(changed) if old else 1
        if changed:
            raw_key = self.blob(raw_html, 'html')
            key = f"revisions/{record['articleId']}/{version:06d}-{uuid.uuid4().hex}.json"
            self.put_bytes(key, encode({'record': record, 'contentHash': digest,
                                       'version': version, 'observedAt': timestamp,
                                       'rawHtmlKey': raw_key}))
        else:
            key = old['snapshotKey']
        meta = {'articleId': record['articleId'], 'contentHash': digest, 'version': version,
                'writeToken': uuid.uuid4().hex,
                'firstSeenAt': old['firstSeenAt'] if old else timestamp,
                'lastSeenAt': timestamp, 'snapshotKey': key,
                'title': record['title'], 'reviewStatus': 'PENDING'}
        self.put_meta(meta, old, changed)
        outcome = 'created' if old is None else 'updated' if changed else 'unchanged'
        return outcome, meta

    def blob(self, data, extension='bin'):
        digest = hashlib.sha256(data).hexdigest()
        key = f'blobs/{digest}.{extension}'
        self.put_bytes(key, data)
        return key

    def save_run(self, summary):
        self.put_bytes(f"runs/{summary['runId']}.json", encode(summary))


class LocalStore(Store):
    def __init__(self, directory):
        self.root = Path(directory)
        self.root.mkdir(parents=True, exist_ok=True)
        self.db = sqlite3.connect(self.root / 'state.sqlite3', timeout=30)
        self.db.executescript('''
            CREATE TABLE IF NOT EXISTS articles (article_id TEXT PRIMARY KEY, metadata TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS revisions (
                article_id TEXT NOT NULL, version INTEGER NOT NULL, snapshot_key TEXT NOT NULL,
                PRIMARY KEY(article_id, version));
            CREATE TABLE IF NOT EXISTS run_cursor (id INTEGER PRIMARY KEY, pending TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS publications (article_id TEXT PRIMARY KEY, receipt TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS failures (article_id TEXT PRIMARY KEY, metadata TEXT NOT NULL);
        ''')

    def get_pending(self):
        row = self.db.execute('SELECT pending FROM run_cursor WHERE id=1').fetchone()
        return json.loads(row[0]) if row else []

    def save_pending(self, previous, pending):
        with self.db:
            self.db.execute('BEGIN IMMEDIATE')
            if self.get_pending() != previous:
                raise RuntimeError('Concurrent change to crawl cursor')
            self.db.execute('INSERT OR REPLACE INTO run_cursor VALUES (1, ?)', (encode(pending).decode(),))

    def get_watch(self):
        path = self.root / 'student-watch.json'
        return json.loads(path.read_bytes()) if path.exists() else {}

    def save_watch(self, previous, current):
        self.put_bytes('student-watch.json', encode(current))

    def get(self, article_id):
        row = self.db.execute('SELECT metadata FROM articles WHERE article_id=?', (article_id,)).fetchone()
        return json.loads(row[0]) if row else None

    def get_failure(self, article_id):
        row = self.db.execute('SELECT metadata FROM failures WHERE article_id=?', (article_id,)).fetchone()
        return json.loads(row[0]) if row else None

    def put_failure(self, article_id, failure):
        with self.db:
            self.db.execute('INSERT OR REPLACE INTO failures VALUES (?,?)', (article_id, encode(failure).decode()))

    def clear_failure(self, article_id):
        # Empty state avoids requiring DynamoDB DeleteItem permission in production.
        if self.get_failure(article_id):
            self.put_failure(article_id, {})

    def read_bytes(self, key):
        path = (self.root / key).resolve()
        if not path.is_relative_to(self.root.resolve()):
            raise ValueError('Archive path escaped data directory')
        return path.read_bytes()

    def get_publication(self, article_id):
        row = self.db.execute('SELECT receipt FROM publications WHERE article_id=?', (article_id,)).fetchone()
        return json.loads(row[0]) if row else None

    def save_publication(self, article_id, receipt):
        with self.db:
            self.db.execute('BEGIN IMMEDIATE')
            previous = self.get_publication(article_id)
            if previous and receipt_revision(previous) > receipt_revision(receipt):
                return
            self.db.execute('INSERT OR REPLACE INTO publications VALUES (?,?)', (article_id, encode(receipt).decode()))

    def all_metadata(self):
        return [json.loads(row[0]) for row in self.db.execute('SELECT metadata FROM articles ORDER BY article_id')]

    def put_bytes(self, key, value):
        path = self.root / key
        if key.startswith('blobs/') and path.exists():
            return
        path.parent.mkdir(parents=True, exist_ok=True)
        temporary = path.with_name(path.name + '.' + uuid.uuid4().hex + '.tmp')
        temporary.write_bytes(value)
        temporary.replace(path)

    def put_meta(self, meta, old, changed):
        with self.db:
            self.db.execute('BEGIN IMMEDIATE')
            if self.get(meta['articleId']) != old:
                raise RuntimeError('Concurrent update; retry on next run')
            self.db.execute('INSERT OR REPLACE INTO articles VALUES (?,?)',
                            (meta['articleId'], encode(meta).decode()))
            if changed:
                self.db.execute('INSERT INTO revisions VALUES (?,?,?)',
                                (meta['articleId'], meta['version'], meta['snapshotKey']))

    def export(self):
        records = []
        for (raw_meta,) in self.db.execute('SELECT metadata FROM articles ORDER BY article_id'):
            meta = json.loads(raw_meta)
            snapshot = json.loads((self.root / meta['snapshotKey']).read_text(encoding='utf-8'))
            records.append({**meta, 'record': snapshot['record'], 'publication': self.get_publication(meta['articleId'])})
        self.put_bytes('review-queue.json', encode(records))
        return len(records)


class AwsStore(Store):
    def __init__(self, table, bucket, s3, source=SOURCE):
        self.source = source
        self.table, self.bucket, self.s3 = table, bucket, s3

    def read_priority_states(self, ids, include_receipts):
        states = {article_id: {} for article_id in ids}
        partitions = {}
        for article_id in states:
            pk = f'{self.source}#{article_id}'
            partitions[pk] = (article_id, 'metadata')
            partitions['FAILURE#' + pk] = (article_id, 'failure')
            if include_receipts:
                partitions['PUBLISH#' + pk] = (article_id, 'receipt')
        keys = [{'pk': pk} for pk in partitions]
        table_name = self.table.name
        for offset in range(0, len(keys), 100):
            request = {table_name: {'Keys': keys[offset:offset + 100], 'ConsistentRead': True}}
            for attempt in range(5):
                result = self.table.meta.client.batch_get_item(RequestItems=request)
                for item in result['Responses'].get(table_name, []):
                    article_id, field = partitions[item['pk']]
                    states[article_id][field] = json.loads(item[field])
                request = result.get('UnprocessedKeys', {})
                if not request:
                    break
                if attempt == 4:
                    raise RuntimeError('DynamoDB did not return all requested crawl states')
                time.sleep(0.05 * (2 ** attempt))
        return states

    def get_pending(self):
        item = self.table.get_item(Key={'pk': f'CURSOR#{self.source}'}, ConsistentRead=True).get('Item')
        return item['pending'] if item else []

    def save_pending(self, previous, pending):
        self.table.put_item(Item={'pk': f'CURSOR#{self.source}', 'pending': pending},
                            ConditionExpression='attribute_not_exists(pk) OR #p = :previous',
                            ExpressionAttributeNames={'#p': 'pending'},
                            ExpressionAttributeValues={':previous': previous})

    def get_watch(self):
        item = self.table.get_item(Key={'pk': f'WATCH#{self.source}'}, ConsistentRead=True).get('Item')
        return json.loads(item['watch']) if item else {}

    def save_watch(self, previous, current):
        self.table.put_item(Item={'pk': f'WATCH#{self.source}', 'watch': encode(current).decode()},
                            ConditionExpression='attribute_not_exists(pk) OR #w = :before',
                            ExpressionAttributeNames={'#w': 'watch'},
                            ExpressionAttributeValues={':before': encode(previous).decode()})

    def get(self, article_id):
        result = self.table.get_item(Key={'pk': f'{self.source}#{article_id}'}, ConsistentRead=True)
        item = result.get('Item')
        return json.loads(item['metadata']) if item else None

    def get_failure(self, article_id):
        item = self.table.get_item(Key={'pk': f'FAILURE#{self.source}#{article_id}'}, ConsistentRead=True).get('Item')
        return json.loads(item['failure']) if item else None

    def put_failure(self, article_id, failure):
        self.table.put_item(Item={'pk': f'FAILURE#{self.source}#{article_id}', 'failure': encode(failure).decode()})

    def clear_failure(self, article_id):
        if self.get_failure(article_id):
            self.put_failure(article_id, {})

    def read_bytes(self, key):
        if not key.startswith(('blobs/', 'revisions/')) or '..' in key:
            raise ValueError('Invalid archive key')
        response = self.s3.get_object(Bucket=self.bucket, Key=key)
        with response['Body'] as stream:
            data = stream.read(12_000_001)
        if len(data) > 12_000_000:
            raise ValueError('Archive object exceeds publication limit')
        return data

    def get_publication(self, article_id):
        item = self.table.get_item(Key={'pk': f'PUBLISH#{self.source}#{article_id}'}, ConsistentRead=True).get('Item')
        return json.loads(item['receipt']) if item else None

    def save_publication(self, article_id, receipt):
        from botocore.exceptions import ClientError
        pk = f'PUBLISH#{self.source}#{article_id}'
        # Older rows only have a JSON receipt. Compare the observed value during rollout.
        for attempt in range(3):
            existing = self.table.get_item(Key={'pk': pk}, ConsistentRead=True).get('Item')
            condition = {'ConditionExpression': 'attribute_not_exists(pk)'}
            if existing:
                if receipt_revision(json.loads(existing['receipt'])) > receipt_revision(receipt):
                    return
                condition = {'ConditionExpression': '#r = :previous',
                             'ExpressionAttributeNames': {'#r': 'receipt'},
                             'ExpressionAttributeValues': {':previous': existing['receipt']}}
            try:
                self.table.put_item(Item={'pk': pk, 'receipt': encode(receipt).decode()}, **condition)
                return
            except ClientError as error:
                if error.response['Error']['Code'] != 'ConditionalCheckFailedException' or attempt == 2:
                    raise

    def put_bytes(self, key, value):
        from botocore.exceptions import ClientError
        try:
            self.s3.put_object(Bucket=self.bucket, Key=key, Body=value, IfNoneMatch='*',
                               ContentType='application/json' if key.endswith('.json') else 'application/octet-stream',
                               ServerSideEncryption='AES256')
        except ClientError as exc:
            if exc.response['Error']['Code'] != 'PreconditionFailed':
                raise

    def put_meta(self, meta, old, changed):
        kwargs = {'ConditionExpression': 'attribute_not_exists(pk)'}
        if old:
            kwargs = {'ConditionExpression': '#metadata = :previous',
                      'ExpressionAttributeNames': {'#metadata': 'metadata'},
                      'ExpressionAttributeValues': {':previous': encode(old).decode()}}
        self.table.put_item(Item={'pk': f"{self.source}#{meta['articleId']}",
                                  'lastSeenAt': meta['lastSeenAt'],
                                  'metadata': encode(meta).decode()}, **kwargs)
