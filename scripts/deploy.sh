#!/usr/bin/env bash
set -euo pipefail

REMOTE_HOST="${DEPLOY_HOST:-nyc}"
REMOTE_DIR="${DEPLOY_DIR:-/root/tire-tg-bot}"
BACKUP_JAR="/tmp/tire-tg-bot-app.jar.bak"
WAIT_TIMEOUT_SEC="${DEPLOY_WAIT_SEC:-60}"

DO_PUSH=false
SKIP_TESTS=false

for arg in "$@"; do
  case "$arg" in
    --push)
      DO_PUSH=true
      ;;
    --skip-tests)
      SKIP_TESTS=true
      ;;
    -h|--help)
      cat <<'EOF'
Использование: ./scripts/deploy.sh [--push] [--skip-tests]

  --push        Выполнить git push origin <текущая_ветка> перед деплоем
  --skip-tests  Пропустить ./gradlew check (оставить только spotlessCheck и bootJar)
EOF
      exit 0
      ;;
    *)
      echo "Неизвестный аргумент: $arg (используйте --help)" >&2
      exit 1
      ;;
  esac
done

REPO_ROOT="$(git rev-parse --show-toplevel)"
cd "$REPO_ROOT"

BRANCH="$(git rev-parse --abbrev-ref HEAD)"
if [ "$BRANCH" = "HEAD" ]; then
  echo "❌ Detached HEAD не поддерживается для деплоя." >&2
  exit 1
fi

if ! git diff --quiet || ! git diff --cached --quiet; then
  echo "⚠️  В рабочей директории есть незакоммиченные изменения:"
  git status --short
  echo "   Они НЕ попадут в сборку (собирается строго зафиксированный HEAD)."
fi

if [ "$DO_PUSH" = true ]; then
  echo "🚀 Отправка ветки $BRANCH в origin..."
  git push origin "$BRANCH"
fi

echo "🔍 Проверка синхронизации HEAD с origin/$BRANCH..."
git fetch origin "$BRANCH" --quiet
LOCAL_HEAD="$(git rev-parse HEAD)"
REMOTE_HEAD="$(git rev-parse "origin/${BRANCH}")"
if [ "$LOCAL_HEAD" != "$REMOTE_HEAD" ]; then
  echo "❌ Локальный HEAD ($LOCAL_HEAD) отличается от origin/$BRANCH ($REMOTE_HEAD)." >&2
  echo "   Запустите ./scripts/deploy.sh --push или выполните git pull." >&2
  exit 1
fi

BUILD_DIR="$(mktemp -d /tmp/tire-deploy-XXXXXX)"
cleanup() {
  rm -rf "$BUILD_DIR"
}
trap cleanup EXIT

SHORT_SHA="$(git rev-parse --short HEAD)"
echo "📦 Экспорт чистого коммита $SHORT_SHA и сборка на ПК..."
git archive HEAD | tar -x -C "$BUILD_DIR"

GRADLE_TASKS="spotlessCheck check bootJar"
if [ "$SKIP_TESTS" = true ]; then
  GRADLE_TASKS="spotlessCheck bootJar"
fi

(
  cd "$BUILD_DIR"
  ./gradlew $GRADLE_TASKS --no-daemon
)

JAR_PATH="$(find "$BUILD_DIR/build/libs" -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar' | head -n 1)"
if [ -z "$JAR_PATH" ] || [ ! -f "$JAR_PATH" ]; then
  echo "❌ Собранный bootJar не найден в $BUILD_DIR/build/libs" >&2
  exit 1
fi

LOCAL_SHA="$(sha256sum "$JAR_PATH" | awk '{print $1}')"
echo "✅ JAR собран: $(basename "$JAR_PATH") (sha256: ${LOCAL_SHA:0:12}...)"

echo "📤 Загрузка app.jar на ${REMOTE_HOST}:${REMOTE_DIR}/app.jar.new..."
scp "$JAR_PATH" "${REMOTE_HOST}:${REMOTE_DIR}/app.jar.new"

REMOTE_SHA="$(ssh "$REMOTE_HOST" "sha256sum '${REMOTE_DIR}/app.jar.new' | awk '{print \$1}'")"
if [ "$LOCAL_SHA" != "$REMOTE_SHA" ]; then
  echo "❌ Контрольная сумма загруженного JAR не совпала (local=$LOCAL_SHA, remote=$REMOTE_SHA)." >&2
  ssh "$REMOTE_HOST" "rm -f '${REMOTE_DIR}/app.jar.new'" || true
  exit 1
fi

echo "🔄 Обновление кода, пересборка и перезапуск контейнера на $REMOTE_HOST..."
ssh "$REMOTE_HOST" "bash -s" -- "$REMOTE_DIR" "$BACKUP_JAR" "$BRANCH" <<'EOF'
set -euo pipefail
REMOTE_DIR="$1"
BACKUP_JAR="$2"
BRANCH="$3"

cd "$REMOTE_DIR"
if [ -f app.jar ]; then
  cp -f app.jar "$BACKUP_JAR"
fi

git pull --ff-only origin "$BRANCH"
mv -f app.jar.new app.jar
docker compose up -d --build
EOF

rollback() {
  echo "⏪ Запуск авто-отката к предыдущему app.jar..." >&2
  ssh "$REMOTE_HOST" "bash -s" -- "$REMOTE_DIR" "$BACKUP_JAR" <<'EOF' || true
set -euo pipefail
REMOTE_DIR="$1"
BACKUP_JAR="$2"
cd "$REMOTE_DIR"
if [ -f "$BACKUP_JAR" ]; then
  cp -f "$BACKUP_JAR" app.jar
  docker compose up -d --build --no-deps app
fi
EOF
}

echo "⏳ Ожидание старта Spring Boot и загрузки расписания (до ${WAIT_TIMEOUT_SEC}с)..."
DEADLINE=$(( $(date +%s) + WAIT_TIMEOUT_SEC ))
READY=false

while [ "$(date +%s)" -lt "$DEADLINE" ]; do
  STATUS_AND_LOGS="$(ssh "$REMOTE_HOST" "bash -s" -- "$REMOTE_DIR" <<'EOF'
cd "$1"
APP_CID="$(docker compose ps -q app 2>/dev/null || true)"
if [ -z "$APP_CID" ]; then
  echo "STATE=missing"
  exit 0
fi
STATE="$(docker inspect -f '{{.State.Status}}' "$APP_CID" 2>/dev/null || echo missing)"
echo "STATE=$STATE"
docker logs "$APP_CID" 2>&1 || true
EOF
)"
  STATE_LINE="$(printf '%s\n' "$STATUS_AND_LOGS" | head -n 1)"
  LOGS="$(printf '%s\n' "$STATUS_AND_LOGS" | tail -n +2)"

  if [ "$STATE_LINE" = "STATE=exited" ] || [ "$STATE_LINE" = "STATE=dead" ] || [ "$STATE_LINE" = "STATE=missing" ]; then
    echo "❌ Контейнер упал ($STATE_LINE)." >&2
    printf '%s\n' "$LOGS" | tail -n 40 >&2
    rollback
    exit 1
  fi

  if printf '%s\n' "$LOGS" | grep -qE "APPLICATION FAILED TO START|OutOfMemoryError| ERROR "; then
    echo "❌ Обнаружена ошибка в логах старта:" >&2
    printf '%s\n' "$LOGS" | tail -n 40 >&2
    rollback
    exit 1
  fi

  if printf '%s\n' "$LOGS" | grep -q "Started App" && printf '%s\n' "$LOGS" | grep -q "Кэш успешно обновлен"; then
    READY=true
    break
  fi

  sleep 3
done

if [ "$READY" != true ]; then
  echo "❌ Таймаут ожидания старта/загрузки кэша (${WAIT_TIMEOUT_SEC}с)." >&2
  ssh "$REMOTE_HOST" "cd '$REMOTE_DIR' && docker compose logs --tail=40 app" >&2 || true
  rollback
  exit 1
fi

echo "🩺 Проверка Telegram API (getMe) и очистка старых образов..."
if ! ssh "$REMOTE_HOST" "cd '$REMOTE_DIR' && docker compose exec -T app sh -c 'wget -qO- \"https://api.telegram.org/bot\${BOT_TOKEN}/getMe\" 2>/dev/null | grep -q \"\\\"ok\\\":true\"'"; then
  echo "❌ Проверка getMe не прошла." >&2
  rollback
  exit 1
fi

ssh "$REMOTE_HOST" "bash -s" -- "$REMOTE_DIR" <<'EOF'
set -euo pipefail
cd "$1"
docker image prune -f >/dev/null
docker compose ps
docker stats --no-stream tire-tg-bot-app-1 tire-tg-bot-db-1
EOF

echo "✅ Деплой коммита $SHORT_SHA успешно завершён!"
