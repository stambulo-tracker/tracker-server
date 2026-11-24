# LarkBox: чистое развёртывание Tracker Server v2

Эти команды предназначены для будущего выполнения владельцем; при подготовке инструкции они на LarkBox не выполнялись. База v1 будет удалена без восстановления. Команды ниже учитывают имена `tracker-server` и `tracker-postgres` из старого Compose. Если фактические имена, проект, mount или владельцы отличаются, остановитесь и определите их вручную; не подставляйте догадки.

**Защита перед запуском.** Ktor API не имеет авторизации. Существующий Cloudflare Tunnel может передать публичный трафик на `127.0.0.1:8080` даже при локальной привязке порта. Без изменения туннеля невозможно гарантировать, что `api.stambulo.com` защищён: до включения реальных данных проверьте существующие правила Cloudflare Access или иную действующую защиту для всех маршрутов и отсутствие обхода. Если защиты нет, не публикуйте API и не отправляйте реальные координаты. Привязка к `192.168.1.50` также делает API доступным устройствам локальной сети. Домен и Tunnel этими инструкциями не изменяются.

## 1. Передача именно подготовленного рабочего дерева

Текущая ветка содержит незакоммиченные и неотслеживаемые файлы, поэтому обычный `git clone` не гарантирует наличие подготовленной версии. На рабочем компьютере из корня проекта в PowerShell создайте архив и передайте его, заменив `<user>` на SSH-пользователя LarkBox:

```powershell
$archive = Join-Path $env:TEMP 'tracker-v2-deploy.tar.gz'
tar -czf $archive --exclude=.git --exclude=.gradle --exclude=build --exclude=.idea --exclude=.env --exclude=.env.* --exclude=tracker-v2-deploy.tar.gz .
scp $archive <user>@192.168.1.50:~/tracker-v2-deploy.tar.gz
```

На LarkBox подключитесь обычным SSH и создайте новую директорию, не накладывая файлы на старую установку:

```bash
set -e
mkdir "$HOME/tracker-server-v2"
tar -xzf "$HOME/tracker-v2-deploy.tar.gz" -C "$HOME/tracker-server-v2"
cd "$HOME/tracker-server-v2"
umask 077
printf 'TRACKER_DB_PASSWORD=%s\n' "$(openssl rand -hex 32)" > .env
chmod 600 .env
docker compose config --quiet
docker compose config --services
docker compose config --volumes
```

Должны быть сервисы `postgres`, `tracker-server` и новый volume `tracker_v2_postgres_data`. Скрипт запуска PostgreSQL применяет `v2-schema.sql` только при создании пустого volume; если volume уже существует, инициализация автоматически не повторяется. Проверьте, что он не существует; если существует — остановитесь, установите владельца и состояние вручную:

```bash
if docker volume inspect tracker_v2_postgres_data >/dev/null 2>&1; then
  echo 'STOP: новый volume уже существует'; false
else
  echo 'Новый volume отсутствует'
fi
```

Выполните `docker compose build` до удаления старых ресурсов. Если сборка не удалась, остановитесь и не продолжайте:

```bash
docker compose build
```

## 2. Проверка принадлежности старых ресурсов

Следующие команды только показывают сведения. Просмотрите образы, Compose labels, все mounts и список контейнеров с этим volume. Продолжайте только если оба контейнера — старая установка Tracker, volume является именно её PostgreSQL volume, и никакой другой контейнер его не использует. Если одного из контейнеров нет или проверки не совпадают — остановитесь.

```bash
docker inspect tracker-server tracker-postgres --format '{{.Name}} image={{.Config.Image}} labels={{json .Config.Labels}} mounts={{json .Mounts}}'
OLD_VOLUME="$(docker inspect tracker-postgres --format '{{range .Mounts}}{{if eq .Destination "/var/lib/postgresql/data"}}{{.Name}}{{end}}{{end}}')"
printf 'Volume старой PostgreSQL: %s\n' "$OLD_VOLUME"
test -n "$OLD_VOLUME" && docker volume inspect "$OLD_VOLUME"
docker ps -a --filter "volume=$OLD_VOLUME" --format '{{.Names}}'
```

Убедитесь, что имя не пустое, это именованный volume старой PostgreSQL, оно не равно `tracker_v2_postgres_data`, а список потребителей не содержит чужих контейнеров. Только после этого выполните удаление. Команды явно адресуют два старых контейнера и проверенный volume; не используйте `docker compose down -v`, `docker volume prune` или общий prune.

```bash
test -n "$OLD_VOLUME" && test "$OLD_VOLUME" != tracker_v2_postgres_data || { echo 'STOP: неверный volume'; exit 1; }
docker stop tracker-server tracker-postgres
docker rm tracker-server tracker-postgres
docker volume rm "$OLD_VOLUME"
```

Docker откажется удалить volume, если другой контейнер всё ещё использует его. При любой ошибке остановитесь и исследуйте её; не удаляйте другие контейнеры.

## 3. Запуск и проверка

```bash
cd "$HOME/tracker-server-v2"
docker compose up -d
docker compose ps
docker compose logs --tail=100 postgres tracker-server
curl --fail --silent --show-error http://127.0.0.1:8080/health; echo
curl --fail --silent --show-error http://127.0.0.1:8080/api/v2/trackers; echo
docker compose exec -T postgres psql -U tracker -d tracker -c '\dt'
```

Ожидается `/health` со статусом `UP`, пустой список устройств и таблицы `devices`, `locations`. Проверка синхронизации использует искусственную точку `(0, 0)`, случайные идентификаторы и текущее время:

```bash
DEVICE_ID="$(cat /proc/sys/kernel/random/uuid)"
POINT_ID="$(cat /proc/sys/kernel/random/uuid)"
MEASURED_AT="$(date -u +'%Y-%m-%dT%H:%M:%SZ')"
printf '{"deviceId":"%s","defaultName":"Test Phone","batteryLevel":80,"locations":[{"id":"%s","latitude":0,"longitude":0,"accuracy":10,"measuredAt":"%s"}]}' "$DEVICE_ID" "$POINT_ID" "$MEASURED_AT" |
  curl --fail --silent --show-error -H 'Content-Type: application/json' --data-binary @- http://127.0.0.1:8080/api/v2/sync; echo
curl --fail --silent --show-error http://127.0.0.1:8080/api/v2/trackers; echo
```

Убедитесь, что `acknowledged` содержит `POINT_ID`, а `rejected` пуст. С другого устройства локальной сети выполните `curl --fail http://192.168.1.50:8080/health` или используйте окружение Postman. Если локальный адрес недоступен, проверьте адрес интерфейса, firewall и отсутствие конфликта порта. Не изменяйте firewall других сервисов без отдельной оценки.

Синхронизация, список, история, переименование и удаление также представлены в коллекции `postman/Tracker-Server-v2.postman_collection.json`; удаление выбранного тестового устройства удаляет все его точки. Для проверки публичного домена сначала подтвердите, что внешний неавторизованный запрос блокируется действующей политикой доступа; затем проверяйте доступ с разрешёнными учётными данными в соответствии с действующей конфигурацией Cloudflare. Без этой проверки публичную работоспособность безопасно подтверждать нельзя.


## Существующий автоматический деплой

`.github/workflows/deploy.yml` остаётся включённым: push в `main` запускает self-hosted runner, который обновляет `/home/stambulo/tracker-server` и выполняет `docker compose up -d --build`. Push в `tracker-v2` этот workflow не запускает. До merge оператору необходимо отдельно подготовить `.env` с `TRACKER_DB_PASSWORD` именно в этом каталоге, проверить сетевую защиту API и освободить порт 8080 от старого Tracker. Новый volume `tracker_v2_postgres_data` должен быть пустым для первичной инициализации. Автоматическое развёртывание не удаляет старые контейнеры или volume и не переносит данные. Эти действия нельзя выполнять автоматически в рамках разрешения конфликтов.
