# 비공개 첨부의 CloudFront 원본 권한 및 임시 파일 수명주기 전환

이 도구는 기존 버킷 정책 또는 수명주기 JSON 파일을 읽고 수정안을 표준 출력으로 반환한다. 실행에는 Python 표준 라이브러리만 필요하다. 운영 설정 내보내기와 수정안은 접근이 제한된 작업 디렉터리에 보관한다.

## 적용 전 대조

1. 배포 설정의 `AWS_S3_PREFIX` 또는 `app.s3.prefix`와 스테이징에서 생성한 업로드 티켓의 키 구성을 대조한다. 서버 기본값은 `camnect`다. `PresignEngine`은 이 값 아래에 `temp/`를 붙인다. 따라서 버킷 최상위 `temp/` 규칙과 서버의 임시 경로는 다를 수 있다. 과거 버전, 이전 prefix 및 다른 서비스가 공유하는 경로도 확인한다.
2. S3 버킷 권한과 수명주기 설정의 최신 원본을 각각 내보낸다. CloudFront에서는 S3 원본, OAC 서명, 연결된 배포, 각 캐시 동작의 원본과 뷰어 경로, Origin path 및 URI 재작성 여부를 확인한다. 공개 읽기 또는 다른 배포의 허용은 각 주체별로 검토한다. 도구는 지정한 단일 OAC 배포와 일치하는 원본 읽기 허용을 확인한다. [AWS의 S3 원본 접근 제어](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-restricting-access-to-s3.html)
3. S3 버전 관리와 Object Lock 설정을 확인한다. 현재 버전 만료는 버전 관리 버킷에서 삭제 마커를 만들 수 있다. 비현재 버전의 영구 삭제, 서류 및 신고 증거의 보관 기간은 각각 별도 정책으로 결정한다. 수명주기 적용 전에 대상 prefix가 재발급 가능한 임시 파일 전용인지 확인한다. 하루 이상 경과한 기존 객체도 적용 대상에 들어간다. [AWS의 수명주기 규칙](https://docs.aws.amazon.com/AmazonS3/latest/userguide/intro-lifecycle-rules.html)

## 원본 접근 정책

아래 입력 변수에는 확인한 로컬 파일 경로, 버킷 및 배포 ARN과 실제 서버 prefix를 넣는다. 입력 원본과 출력에는 서로 다른 파일 경로를 사용한다. 파일과 출력 JSON에는 운영 식별자와 기존 권한 구성이 포함될 수 있다.

```sh
python3 .github/deploy/private_storage_plan.py policy \
  --existing "$CURRENT_POLICY" --prefix "$APP_PREFIX" \
  --bucket-arn "$BUCKET_ARN" --distribution-arn "$DISTRIBUTION_ARN" > "$PHASE_ONE_PROPOSAL"
```

1단계는 아래 경로에 그 배포의 S3 객체 및 지정 버전 읽기 거부를 추가한다. 서버 IAM 주체가 권한 검사 후 발급하는 직접 S3 서명 URL은 별도의 주체를 사용한다.

| 서버 prefix 아래 대상 | 앱의 정상 전달 경로 |
| --- | --- |
| `temp/*` | 업로드 티켓으로 쓰고 커밋 후 최종 경로 사용 |
| `verification/*`, `reports/*` | 서류 심사 및 신고 증거 API의 권한 검사와 서명 URL |
| `portfolio/*/assets/*` | 포트폴리오 열람 자격 확인 후 서명 URL |
| `community/posts/post-*/attachments/*` | 게시글 열람 자격 확인 후 서명 URL |
| `activity/activities/activity-*/attachments/*` | 공고 상세에서 발급하는 첨부 서명 URL |

커뮤니티 첫 이미지 미리보기, 공고 썸네일 및 수집 포스터, 프로필 이미지, 공용 포트폴리오 기본 이미지는 현재 공개 이미지 경로를 사용한다. 포트폴리오의 사용자 업로드 썸네일은 공개 여부가 바뀌어도 동일한 키를 사용한다.

2단계는 포트폴리오 목록, 상세, 프로필 미리보기 등 모든 응답에서 사용자 업로드 썸네일을 단기 서명 URL로 제공하는 서버 버전을 먼저 배포한 뒤 진행한다. 전환 후 사용자 업로드 썸네일의 CloudFront 읽기를 추가 차단한다. 공용 기본 이미지는 계속 CDN으로 제공한다. 최신 버킷 정책을 다시 내보내고 아래 수정안을 생성한다.

```sh
python3 .github/deploy/private_storage_plan.py policy \
  --existing "$LATEST_POLICY" --prefix "$APP_PREFIX" \
  --bucket-arn "$BUCKET_ARN" --distribution-arn "$DISTRIBUTION_ARN" \
  --signed-portfolio-previews > "$PHASE_TWO_PROPOSAL"
```

단계마다 원본과 수정안을 구조적으로 비교한다. 기존 문장, 다른 서비스 principal, 서버 업로드 및 서명 다운로드 권한이 보존되고 대상 배포와 키만 추가되었는지 확인한다. 내보낸 이후 정책이 바뀌었으면 최신 값으로 다시 생성한다. 운영 담당자가 변경 창에서 해당 버킷에 승인된 수정안을 반영한다. 저장된 버킷 정책을 다시 읽어 비교한다.

### 기존 캐시와 완료 확인

- S3 원본 거부를 적용한 다음 CloudFront 무효화를 요청한다. 뷰어 요청 경로를 기준으로 대상 `temp/`, `verification/`, `reports/`, `portfolio/`, `community/posts/`, `activity/activities/` 하위를 끝의 `*` 하나로 지정한다. 2단계에서는 포트폴리오 트리를 다시 무효화한다. Origin path 또는 URI 재작성이 있으면 실제 뷰어 경로로 바꿔 원래 URI와 재작성 URI 모두 포함한다. 원본 정책에서 쓴 중간 와일드카드는 무효화 경로에서 다른 의미가 있다. 넓은 prefix를 무효화하면 공개 썸네일도 일시적으로 원본을 다시 읽으므로 배포 시간에 원본 부하를 확인한다. [AWS의 무효화 경로 규칙](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/invalidation-specifying-objects.html)
- AWS 콘솔에서 배포 상태와 무효화 `Completed`를 확인한다. 사전 준비한 QA 자료로 앱의 허가된 첨부 열기, 공개 미리보기 표시, 비공개 포트폴리오 권한 변경을 확인한다. 증빙 원본과 사용자 신고 자료는 검증 자료로 사용하지 않는다.
- 새 코드가 사용자 썸네일을 표시하지 못하면 서명 URL을 발급하는 서버 경로를 먼저 복구한다. 정책을 되돌리는 경우 동시 편집을 대조하고 해당 단계에서 추가한 문장만 검토해 되돌린다. 권한을 넓히면 기존 캐시와 배포 범위를 다시 확인한다.

## 임시 업로드 수명주기

```sh
python3 .github/deploy/private_storage_plan.py lifecycle \
  --existing "$CURRENT_LIFECYCLE" --prefix "$APP_PREFIX" \
  --source-rule-id "$LEGACY_TEMP_RULE_ID" > "$LIFECYCLE_PROPOSAL"
```

기존 `temp/`의 활성 1일 만료 규칙을 확인하고 실제 서버 prefix 아래 `temp/`에 1일 현재 버전 만료 규칙을 추가한다. 기존 규칙과 전체 설정을 보존한다. 대상에 충돌하는 규칙 또는 ID가 있으면 수정안을 출력하기 전에 종료한다. 태그, 크기, 버킷 전체를 대상으로 하는 다른 규칙과의 중첩은 운영자가 대조한다. 콘솔에서는 새 규칙을 추가한 뒤 전체 설정을 다시 확인한다. API로 적용할 경우 `Rules`와 내보내기에 포함된 전환 기본 최소 크기 설정을 각각 해당 필드에 반영한다. 적용 후 콘솔에서 상태, 대상 prefix와 만료 시점을 확인한다. 규칙 비활성화는 이후 만료에 적용되며 이미 만료 처리된 객체의 복구 가능성은 버전 관리와 보관 구성에 따라 달라진다.
