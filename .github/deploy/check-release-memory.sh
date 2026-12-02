#!/usr/bin/env bash
set -euo pipefail

[[ $(uname -m) == aarch64 ]]
[[ ${IMAGE_NAMESPACE:?Docker Hub namespace is required} =~ ^[a-z0-9][a-z0-9_-]+$ ]]
[[ ${RELEASE_SHA:?main commit is required} =~ ^[a-f0-9]{40}$ ]]
repository="$IMAGE_NAMESPACE/camnect-server"
if [[ ${REQUIRE_BUILD_DIGEST:-false} == true ]]; then
  [[ ${RELEASE_DIGEST:?Build must provide the image digest} =~ ^sha256:[a-f0-9]{64}$ ]]
  [[ $RELEASE_SHA == "${GITHUB_SHA:?Workflow commit is required}" ]]
  image="$repository@$RELEASE_DIGEST"
else
  image="$repository:sha-$RELEASE_SHA"
fi
docker pull --platform linux/arm64 "$image" >/dev/null
[[ $(docker image inspect -f '{{.Os}}/{{.Architecture}}' "$image") == linux/arm64 ]]
image_id=$(docker image inspect -f '{{.Id}}' "$image")
digest=$(docker image inspect -f '{{index .RepoDigests 0}}' "$image")
summary=${GITHUB_STEP_SUMMARY:-/dev/stdout}
echo "Native ARM image for \`$RELEASE_SHA\` (\`${digest##*@}\`)" >> "$summary"

network=$(docker network create --internal "release-memory-${GITHUB_RUN_ID:-local}-$$")
app='' mysql='' redis=''
cleanup() {
  result=$?
  if (( result != 0 )) && [[ -n $app ]]; then
    docker inspect -f 'App state: {{json .State}}' "$app" || true
    docker logs --tail 80 "$app" || true
  fi
  for id in "$app" "$mysql" "$redis"; do
    if [[ -n $id ]]; then docker rm -fv "$id" >/dev/null || true; fi
  done
  docker network rm "$network" >/dev/null || true
}
trap cleanup EXIT

mysql=$(docker run -d --network "$network" --network-alias mysql \
  -e MYSQL_ROOT_PASSWORD=test-root -e MYSQL_DATABASE=candidate -e MYSQL_USER=app -e MYSQL_PASSWORD=test-app \
  mysql:8.0.45 --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci)
redis=$(docker run -d --network "$network" --network-alias redis redis:7.4-alpine)
sql() { docker exec -i -e MYSQL_PWD=test-app "$mysql" mysql -h127.0.0.1 -uapp candidate "$@"; }
for attempt in {1..60}; do
  if sql -e 'SELECT 1' >/dev/null 2>&1; then break; fi
  sleep 2
done
sql -e 'SELECT 1' >/dev/null
app=$(docker run -d --network "$network" --user 10001:10001 --cap-drop ALL \
  --security-opt no-new-privileges --memory 864m --memory-swap 864m --cpus 2 \
  -e SPRING_PROFILES_ACTIVE=prod -e JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=60.0 \
  -e 'SPRING_DATASOURCE_URL=jdbc:mysql://mysql:3306/candidate?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=Asia/Seoul&characterEncoding=utf8' \
  -e SPRING_DATASOURCE_USERNAME=app -e SPRING_DATASOURCE_PASSWORD=test-app -e REDIS_HOST=redis \
  -e AWS_REGION=ap-northeast-2 -e AWS_S3_BUCKET=isolated-test -e AWS_EC2_METADATA_DISABLED=true \
  -e AWS_ACCESS_KEY_ID=test -e AWS_SECRET_ACCESS_KEY=test -e APP_PUSH_ENABLED=false \
  -e MAIL_USERNAME=probe@example.invalid -e MAIL_PASSWORD=test -e SPRING_MAIL_HOST=localhost \
  -e APP_GIFTICON_EXPORT_CRON=- -e APP_GIFTICON_EXPORT_RETRY_CRON=- \
  -e JWT_SECRET="$(openssl rand -base64 64 | tr -d '\n')" "$image_id")

ready() {
  ip=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$app")
  for attempt in {1..90}; do
    [[ $(docker inspect -f '{{.State.Running}}' "$app") == true ]] || return 1
    if curl -fs --max-time 3 "http://$ip:8082/actuator/health/readiness" | jq -e '.status == "UP"' >/dev/null; then return 0; fi
    sleep 2
  done
  echo 'Readiness timed out' >&2
  return 1
}

exercise() {
  local stage=$1 requests=$2
  local base="http://$ip:8080/api/activity"
  # Alternate the public list and a seeded public detail at concurrency eight.
  for ((i=0; i<requests; i++)); do
    if (( i % 2 == 0 )); then echo "$base?size=20"; else echo "$base/$((900001 + (i / 2) % 80))"; fi
  done | xargs -r -P 8 -n 1 bash -euo pipefail -c \
    'curl -fsS --max-time 30 "$1" | jq -e ".status == 200 and .data != null" >/dev/null' _
  local peak limit swap kills
  peak=$(docker exec "$app" cat /sys/fs/cgroup/memory.peak)
  limit=$(docker exec "$app" cat /sys/fs/cgroup/memory.max)
  swap=$(docker exec "$app" cat /sys/fs/cgroup/memory.swap.max)
  kills=$(docker exec "$app" awk '$1 == "oom_kill" {print $2}' /sys/fs/cgroup/memory.events)
  echo "$stage: $requests successful HTTP requests, peak $peak bytes / $limit bytes, swap limit $swap bytes, oom_kill $kills" | tee -a "$summary"
  [[ $peak =~ ^[1-9][0-9]*$ && $limit == 905969664 && $swap == 0 && $kills == 0 ]]
  [[ $(docker exec "$app" id -u) == 10001 ]]
  [[ $(docker inspect -f '{{.State.Running}} {{.State.OOMKilled}}' "$app") == 'true false' ]]
}

ready
sql <<'SQL'
INSERT INTO users(user_id, created_at, updated_at, name, username, password_hash, role, status)
VALUES (900001, NOW(6), NOW(6), 'Fixture author', 'fixture_author', 'disabled', 'USER', 'ACTIVE');
INSERT INTO external_activities(activity_id, user_id, category, title, context, created_at, status, organizer)
WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<80)
SELECT 900000+n, 900001, 'EXTERNAL', CONCAT('Announcement ',n), REPEAT('sample ',80), NOW(6), 'OPEN', 'Fixture' FROM seq;
SQL
exercise 'Cold start' 480
docker stop --time 45 "$app" >/dev/null
[[ $(docker inspect -f '{{.State.ExitCode}} {{.State.OOMKilled}}' "$app") =~ ^(0|143)\ false$ ]]
docker start "$app" >/dev/null
ready
exercise 'After restart' 120
