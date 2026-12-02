# 발송 결과가 미확정인 기프티콘 주문 대사

기본 10분 발송 재시도에서 1시간 이상 SENDING인 배치를 발견하면 GIFTICON_EXPORT_RECONCILIATION_REQUIRED와 오래된 배치 ID 최대 20건을 기록한다. 아래 조회로 모든 미확정 배치와 파일명을 확인한다.

```sql
SELECT export_batch_id, delivery_attempt_count, last_attempt_at, file_name, item_count
FROM gifticon_export_batches
WHERE delivery_status = 'SENDING'
ORDER BY last_attempt_at, export_batch_id;
```

1. 해당 시도의 발송 프로세스가 종료되었는지 확인한다. 배치 ID, 파일명, 주문 건수와 시각을 기준으로 SMTP 제공자 접수 로그와 수신처에 대사한다. 결과가 불분명하면 SENDING을 유지한다.
2. 접수 확인은 ACCEPTED, 발송 전에 중단되어 접수되지 않았음이 확인된 경우는 NOT_SENT로 기록한다. 담당자, 대사 근거 및 시각을 운영 기록에 남긴다.
3. DB 세션에서 조회한 값으로 @batch_id, @attempt_count, @last_attempt_at을 설정하고 @verdict에 확인 결과를 설정한다. 같은 세션에서 아래 파일을 실행한다. 변경 건수 1을 확인한다. 0이면 상태가 이미 달라졌으므로 현재 행을 다시 조회한다.

```sql
SOURCE ops/gifticon/reconcile-delivery.sql;
```

ACCEPTED는 SUBMITTED로 확정한다. 파일 삭제 정책을 사용하는 환경에서는 커밋 후 조회한 배치 파일을 삭제한다. NOT_SENT는 다음 재시도 주기에 READY로 발송한다. 기존 시도 횟수는 보존한다.
