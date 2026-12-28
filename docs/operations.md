# Quicksilver 운영 런북

이 문서는 M3(다중 기기 접속)의 토큰 준비, `qs-server.sh` 기동, Tailscale HTTPS 노출 절차를 다룬다. 인증·권한의 정본은 [HTTP 인증 헤더 및 권한 등급](contracts.md#43-인증-헤더-및-권한-등급)이며, 결정 근거는 [ADR-0007](adr/ADR-0007-bearer-token-auth-and-capabilities.md)에 있다.

## 1. 토큰 준비

토큰은 최소 256비트의 무작위 Opaque 문자열로 만든다. 서버에는 가능하면 원문 `:token/secret` 대신 SHA-256 해시(`:token/sha256`)만 보관한다.

### 도구로 발급

`just token-new <id> <role>`는 `SecureRandom` 32바이트를 padding 없는 URL-safe Base64(`qs_` 접두어)로 인코딩한 원문 토큰과 `:token/sha256` 해시 엔트리를 출력한다. 디스크에 파일을 쓰지 않는다. 표준 출력의 `tokens.edn entry` 줄을 `tokens.edn`에 붙여 넣고, `Client token`은 `QS_TOKEN` 또는 권한 `600`인 `config.edn`의 `:token`에만 보관한다.

```sh
just token-new laptop-read read
# tokens.edn entry: {:token/id ... :token/sha256 ...}
# Client token: qs_... (한 번만 표시)
```

### 수동 생성(대안)

```sh
# 256비트 무작위 토큰 (64자 hex)
READ_TOKEN="$(openssl rand -hex 32)"
APPEND_TOKEN="$(openssl rand -hex 32)"
ADMIN_TOKEN="$(openssl rand -hex 32)"

# SHA-256 해시 (줄바꿈을 넣지 않도록 printf 사용)
READ_HASH="$(printf '%s' "$READ_TOKEN" | sha256sum | awk '{print $1}')"
APPEND_HASH="$(printf '%s' "$APPEND_TOKEN" | sha256sum | awk '{print $1}')"
ADMIN_HASH="$(printf '%s' "$ADMIN_TOKEN" | sha256sum | awk '{print $1}')"
```

### 토큰 설정 스키마

`tokens.edn`과 인라인 EDN 모두 **비어 있지 않은 토큰 엔트리 벡터 하나**를 값으로 가진다. 주석·공백은 허용하지만 두 번째 EDN 폼이나 잘못된 후행 입력은 거부한다.

| 키 | 조건 |
|---|---|
| `:token/id` | 벡터 내에서 고유한 비공백 문자열. `whoami`에 표시되는 식별자이므로 토큰 원문·해시를 넣지 않는다. |
| `:token/role` | `:read`, `:append`, `:admin` 중 하나 |
| `:token/secret` | 비공백 문자열. 테스트·임시 개발용 |
| `:token/sha256` | 소문자 16진수 64자 문자열. 운영에서는 원문 대신 이 값을 사용 |

`:token/id`와 `:token/role`은 필수다. `:token/secret`과 `:token/sha256`은 **정확히 하나만** 허용하며, 다른 키는 허용하지 않는다.

```clojure
[{:token/id "laptop-read"
  :token/role :read
  :token/sha256 "여기에 READ_HASH"}
 {:token/id "phone-append"
  :token/role :append
  :token/sha256 "여기에 APPEND_HASH"}
 {:token/id "ops-admin"
  :token/role :admin
  :token/sha256 "여기에 ADMIN_HASH"}]
```

서버는 토큰 원문과 해시를 로그·오류 응답·`GET /sys/whoami`에 노출하지 않는다. 설정 형식이나 파일을 잘못 지정했을 때의 동작은 [서버 기동](#2-서버-기동)을 따른다.

### 파일 권한

토큰 파일과 CLI 설정 파일은 소유자만 읽을 수 있게 둔다.

```sh
install -d -m 700 "$HOME/.config/quicksilver"
# 위 예시의 tokens.edn을 "$HOME/.config/quicksilver/tokens.edn"에 저장한다.
chmod 600 "$HOME/.config/quicksilver/tokens.edn"
stat -c '%a %n' "$HOME/.config/quicksilver/tokens.edn"

# CLI :token을 파일에 둘 때만
if [ -f "$HOME/.config/quicksilver/config.edn" ]; then
  chmod 600 "$HOME/.config/quicksilver/config.edn"
  stat -c '%a %n' "$HOME/.config/quicksilver/config.edn"
fi
```

### 로컬 개발 인증 초기화

`just dev-auth-init`은 `.local/auth/`(권한 `700`)에 로컬 개발용 `tokens.edn`(권한 `600`, `dev-admin`·`dev-append`·`dev-read`의 `:token/sha256`만 포함)과 `dev.env`(권한 `600`, `dev-admin` 원문 토큰과 `QS_AUTH_TOKENS_FILE` export)를 만든다. `.local/`은 Git에서 무시되며, 기존 파일이 있으면 `--force` 없이 종료 `1`로 거부한다.

```sh
mise x -- just dev-auth-init
. .local/auth/dev.env
stat -c '%a %n' .local/auth .local/auth/tokens.edn .local/auth/dev.env
mise x -- just server
```

- 기본값은 저장소 아래 `.local/auth`다. 격리된 디렉터리가 필요하면 `mise x -- just -- dev-auth-init --dir /tmp/qs-auth`처럼 실행하고, 재발급은 `--force`를 붙인다.
- `dev.env`에는 `dev-admin` 원문만 들어가며 나머지 두 역할은 해시만 생성된다. 민감한 셸 세션에 남기지 말고, 무인증 `just dev`와 혼용하지 않는다.
- 이 루틴은 로컬 개발용이다. 운영 토큰은 `just token-new`로 발급해 `tokens.edn`과 분리된 시크릿 경로에 둔다.

## 2. 서버 기동

| 우선순위 | 설정 소스 | 선택 동작 |
|---|---|---|
| 1 | `QS_AUTH_TOKENS_FILE` | UTF-8 EDN 파일 경로. 두 환경변수가 모두 있으면 이 파일만 읽는다. |
| 2 | `QS_AUTH_TOKENS_EDN` | EDN 문자열. 파일 환경변수가 설정되지 않은 경우에만 읽는다. |

신뢰된 코드가 설정을 주입하면 환경변수보다 우선한다. 주입 형태와 제약은 [ADR-0007의 `:auth` 주입 불변식](adr/ADR-0007-bearer-token-auth-and-capabilities.md#21-auth-주입-불변식)을 따른다. `QS_HOST`는 Tailscale 프록시가 로컬에서 접근할 수 있도록 루프백(`127.0.0.1`)을 권장한다.

```sh
export QS_AUTH_TOKENS_FILE="$HOME/.config/quicksilver/tokens.edn"
export QS_HOST="127.0.0.1"
export QS_PORT="18081"
mise x -- just server
```

### Fail-Closed와 무인증 개발 모드

- 선택된 설정이 잘못되면 **기동을 즉시 중단**한다. 빈 환경변수 값, 존재하지 않는 파일, 읽기 실패, EDN 파싱 오류·여분의 폼, 빈 벡터 `[]`, 그 밖의 스키마 위반(중복 ID·두 비밀 키 동시 지정 등)이 이에 해당한다. 파일이 지정된 상태에서 실패하면 유효한 인라인 값이 있어도 사용하지 않으며 무인증으로도 폴백하지 않는다.
- 두 환경변수와 코드 주입이 **모두 미설정**일 때만 `:auth/mode :disabled`로 기동한다. 서버 실행 진입점은 `stderr`에 `WARN`을 남겨 인증 설정을 추가하고 루프백 밖에 노출하지 말라고 안내한다. 잘못된 값을 설정하는 것은 미설정과 다르다.
- [서버 실행 스크립트](../scripts/qs-server.sh)는 두 인증 환경변수를 하위 `clojure` 프로세스에 그대로 전달하고 마지막에 `exec`로 JVM에 제어를 넘긴다. 운영에서는 인증이 활성화됐는지 확인한 뒤 외부 접근을 연결한다.

### 동작 확인

```sh
curl -fsS http://127.0.0.1:18081/sys/health
# EDN 봉투의 :data에 {:status :ok :auth/mode :enabled}가 포함된다.

QS_TOKEN="$READ_TOKEN" qs whoami
# auth: enabled, token id: laptop-read, role: read
```

토큰 없이 보호 엔드포인트를 호출하면 `401` + `WWW-Authenticate`를 받고 CLI는 종료 코드 `1`로 안내한다. 유효한 토큰이지만 권한이 부족하면 `403`이다.

## 3. CLI에 토큰 전달

토큰은 CLI 플래그로 전달하지 않는다. `--token` 플래그는 제공하지 않으며, 프로세스 목록·셸 히스토리에 토큰이 남는 경로를 피하기 위해 다음 두 경로만 사용한다.

1. 환경변수 `QS_TOKEN` (우선)
2. XDG `config.edn`의 `:token` (파일 권한 `600`)

```sh
export QS_TOKEN="$READ_TOKEN"
qs config   # token은 마스킹되어 표시되고 출처(env/file/default)가 함께 출력된다.
```

```clojure
;; "$HOME/.config/quicksilver/config.edn"
{:url "http://127.0.0.1:18081"
 :token "..."}
```

`qs config init`이 만드는 템플릿에는 `:token`이 주석 예시로만 들어간다. CLI의 `qs config`는 원문 대신 앞 4자 + `...` + 뒤 4자(길이 12 이상), `***`(12 미만), `nil`(미설정)만 출력한다. `QS_TOKEN`은 `config.edn`의 `:token`보다 우선한다.

## 4. Tailscale HTTPS로 노출

`tailscale serve`는 서버의 HTTPS 관문 역할을 하고, Quicksilver의 Bearer 인증은 그 안쪽의 두 번째 방어선이다. 두 계층을 모두 유지한다.

1. 서버가 루프백에서 인증 활성화 상태로 떠 있는지 확인한다.
2. Tailscale이 설치·로그인된 호스트에서 Tailnet HTTPS를 활성화한 뒤 로컬 `18081`을 [Tailscale Serve](https://tailscale.com/docs/features/tailscale-serve)로 노출한다.

```sh
# Tailscale 버전·권한에 따라 sudo가 필요할 수 있다.
tailscale serve --bg 18081
tailscale serve status
```

- 출력에 `https://<machine>.<tailnet>.ts.net`과 `127.0.0.1:18081` 프록시가 보이면 된다. HTTPS 인증서·MagicDNS가 꺼져 있으면 Tailscale 관리 콘솔에서 먼저 활성화한다.
- 이 절의 18081이 세션 게이트웨이를 가리키는 경우 native M4 API의 base URL은 `https://<machine>.<tailnet>.ts.net/.api`다. CLI/TUI의 `QS_URL`도 `/.api`를 포함해야 하며, 백엔드 18082를 직접 공개하지 않는다. 브라우저는 세션 쿠키/BFF만 쓴다.
- `tailscale serve`가 권한 오류를 내면 호스트 관리자 권한으로 실행하거나 Tailscale의 operator를 설정한다.
- 지점 간 접근은 Tailnet ACL로 추가 제한한다. Bearer 토큰과 Tailnet ACL은 서로 대체하지 않는 2중 방어다.

노트북·휴대폰의 `qs`/클라이언트에는 HTTPS 주소를 설정한다.

```sh
export QS_URL="https://<machine>.<tailnet>.ts.net"
export QS_TOKEN="$READ_TOKEN"
qs health --format edn
qs whoami
```

- `QS_HOST=0.0.0.0`로 서버를 직접 노출하지 않는다. 원격 접근은 `tailscale serve`를 통한다.
- `?token=` 쿼리 파라미터는 서버가 인증에 사용하지 않는다. 토큰은 항상 `Authorization: Bearer` 헤더나 CLI 설정으로만 전달한다.
- 토큰은 Tailnet 밖으로 유출되지 않도록 하며, 기기 분실·유출 시 즉시 `tokens.edn`에서 해당 `:token/id`를 제거하고 서버를 재기동한다.

## 5. 검증·장애 대응

```sh
# 인증 모드 확인
curl -fsS http://127.0.0.1:18081/sys/health

# 토큰 없이 보호된 경로를 요청하면 HTTP 401과 WWW-Authenticate가 반환된다.
curl -si http://127.0.0.1:18081/q/today

# 역할 확인
QS_TOKEN="$APPEND_TOKEN" qs whoami

# 서버 종료
kill -TERM <server-pid>
```

- `401`은 토큰 누락 또는 불일치, `403`은 토큰은 유효하지만 역할이 부족한 경우다. CLI 안내에 따라 `QS_TOKEN`·`config.edn`을 점검한다.
- `QS_AUTH_TOKENS_FILE`이 있는데 파일을 찾지 못하거나 읽기 실패하면 서버가 기동하지 않는 것이 정상이다. 파일 경로·권한(`600`)을 확인하고 재기동한다.
- 토큰 교체는 `just token-new`로 새 엔트리를 만들어 `tokens.edn`의 해당 토큰 줄을 교체하고 서버를 재기동해 반영한다. 기기 분실 시 해당 `:token/id` 줄을 제거한 뒤 재기동한다. 자동 회전 스케줄러는 제공하지 않는다.

## 6. 라이브 백업과 복원

### 라이브 추출과 체크섬 확인

인증이 활성화된 서버에는 **`:admin` 토큰**으로 접속한다. 백업은 암호화되지 않은 평문 EDN이다. 소유자만 접근할 수 있는 별도 백업 디렉터리에 스냅샷과 체크섬을 함께 보관한다. 서버는 백업하는 동안 계속 서비스할 수 있다.

```sh
backup_dir="$HOME/.local/state/quicksilver/backups"
install -d -m 700 "$backup_dir"
backup="$backup_dir/backup-$(date +%Y%m%dT%H%M%S).edn"
QS_TOKEN="$ADMIN_TOKEN" qs export -o "$backup"
(cd -- "$backup_dir" && sha256sum -c -- "${backup##*/}.sha256")
```

- 파일과 사이드카는 권한 `600`이다. 같은 이름의 어느 파일이든 존재하면 기본적으로 거부한다. `--force`로 교체할 때에도 두 파일의 게시가 하나의 트랜잭션은 아니므로, 중단 뒤에는 `sha256sum -c`로 쌍을 다시 검증한다.
- `qs export`의 기본 stdout은 HTTP 봉투 없이 스냅샷 EDN만 담는다. 백업 파일·사이드카 쌍이 필요하면 리다이렉션보다 `-o`를 사용한다. 체크섬은 손상 검사용이며 백업의 출처를 증명하지 않는다.

### 복원 드릴과 운영 전환

```sh
# 임시 빈 DB에 복원하고 닫은 뒤 재추출하여 비교한다.
mise x -- just backup-drill "$backup"
# 운영 복원은 체크섬 부재까지 실패로 처리한다.
mise x -- just -- restore "$backup" /absolute/path/quicksilver-restored --require-checksum
```

- 드릴은 `:exported-at`만 제외하고 원본과 재추출 스냅샷을 대조하며, 임시 DB를 정리한다. 성공하면 로그·일일 실체 건수와 SHA-256을 출력한다.
- 복원 대상의 상위 디렉터리는 미리 준비한다. 대상 자체는 새 경로 또는 빈 디렉터리여야 하며, 비어 있지 않거나 체크섬이 불일치하면 복원 전에 중단한다. **어떤 플래그로도 기존 비빈 DB를 덮어쓰지 않는다.** 사이드카가 있으면 플래그 없이도 항상 검증한다. `--require-checksum`은 드릴에서도 사용 가능하고, 지정하면 없는 사이드카 역시 실패다. 성공은 종료 `0`, 검증·복원 실패는 `1`, 인자 오류는 `2`다.
- 전환 순서: **새 빈 디렉터리에 복원 → 해당 경로로 임시 서버를 루프백에 기동해 `qs stats`, `qs logs --format edn`, `qs day <일자>`로 확인 → 두 서버를 종료하고 운영 DB 경로를 검증된 디렉터리로 교체**. 전환 전 원본 디렉터리는 롤백용으로 별도 보관한다.
- 운영 백업·드릴 주기 실행은 [9절](#9-systemd-백업드릴-타이머)의 타이머 템플릿을 사용한다. 타이머가 만드는 백업도 같은 추출·드릴 절차를 따른다.

## 7. 오프라인 스풀과 qs sync

스풀 경로는 `QS_SPOOL_FILE` 환경변수 > `$XDG_STATE_HOME/quicksilver/spool.ednl` > `$HOME/.local/state/quicksilver/spool.ednl` 순이다. 부모 디렉터리는 자동으로 만들고 파일 권한은 `600`이다. 한 줄에 `LogEntryInput` EDN 맵 1건을 기록하며 `#uuid`·`#inst` 타입을 보존한다.

```sh
export QS_SPOOL_FILE="$HOME/.local/state/quicksilver/spool.ednl"
qs add "오프라인 포착" -t offline
# 서버에 연결할 수 없거나 HTTP 5xx면 위 명령은 스풀에 적재하고 종료 코드 3을 반환한다.
qs sync --status   # 네트워크 없이 경로와 대기 건수 확인
export QS_TOKEN="$APPEND_TOKEN"
qs sync            # :append 권한으로 최대 100건씩 POST /cmd/logs
qs sync --format edn
```

- `qs add`는 요청 전에 UUIDv7과 `:log/at`을 확정하므로, 서버가 커밋했지만 응답을 받지 못한 경우에도 같은 `:log/id`를 다시 보낸다. `400`/`401`/`403`/`404`와 `qs focus`는 스풀 대상이 아니다.
- `qs sync`는 성공한 배치마다 확인된 항목을 제거해 부분 진행을 보존한다. `401`/`403`/`400`·`5xx`·연결 실패에서는 미확정 항목을 남기고 종료 `1`로 끝난다. 성공 출력은 `inserted N, skipped M, pending 0`이고, `--format edn`은 같은 내용을 맵으로 출력한다.
- 스풀 파일이 없거나 비어 있으면 `qs sync`는 요청 없이 `inserted 0, skipped 0, pending 0`으로 성공한다. `--status`는 파일을 만들지 않는다.
- 손상된 EDN 줄이 하나라도 있으면 `qs sync`는 파일을 수정하지 않고 해당 줄 번호를 `stderr`에 출력한 뒤 종료 `1`한다. 이 상태에서는 서버에 요청하지 않는다.
- 수동 복구는 `qs sync --status`로 줄 번호를 확인하고 파일을 먼저 백업한 뒤, 손상된 줄만 고치거나 제거해 다시 `qs sync --status`로 검증한 다음 `qs sync`한다. 파일 권한이 바뀌지 않았는지 `stat`으로 확인한다. 스풀을 삭제하면 해당 오프라인 기록은 유실되므로 복구 전에 별도 보관한다.

## 8. SIGTERM 안전 종료와 systemd 상주 서비스

`scripts/qs-server.sh`는 마지막 JVM 호출을 `exec`로 실행하므로 래퍼 셸이 남지 않고 `SIGTERM`이 JVM 프로세스에 직접 전달된다. `quicksilver.server.main`의 shutdown hook은 한 번만 `ig/halt!`를 호출하고, HTTP 리스너 → 핸들러 → Datalevin store 순으로 자원을 해제한 뒤 `Quicksilver server stopped`를 표준 출력에 남긴다. 종료가 끝나면 포트가 닫히고 DB 잠금이 풀려 같은 `QS_DB_PATH`로 즉시 재기동할 수 있다.

```sh
# systemd 또는 수동 테스트에서 JVM PID에 SIGTERM 전달
kill -TERM <server-pid>
# 정상 종료: 프로세스 종료 코드 143, 로그에 "Quicksilver server stopped"
# 이후 포트 해제와 동일 DB 재기동을 확인한다.
```

### `quicksilver.service` 예시

`~/.config/quicksilver/server.env`(권한 `600`)에는 토큰 원문 대신 경로만 둔다. `/home/USER`와 저장소 경로는 실제 값으로 바꾼다.

```ini
# ~/.config/quicksilver/server.env
QS_DB_PATH=/home/USER/.local/share/quicksilver/db
QS_HOST=127.0.0.1
QS_PORT=18081
QS_AUTH_TOKENS_FILE=/home/USER/.config/quicksilver/tokens.edn
```

```ini
# ~/.config/systemd/user/quicksilver.service
[Unit]
Description=Quicksilver server
After=network.target

[Service]
Type=simple
WorkingDirectory=/home/USER/quicksilver
Environment=PATH=/home/USER/.local/share/mise/shims:/usr/local/bin:/usr/bin:/bin
EnvironmentFile=/home/USER/.config/quicksilver/server.env
ExecStart=/usr/bin/env bash /home/USER/quicksilver/scripts/qs-server.sh
Restart=on-failure
RestartSec=5
KillSignal=SIGTERM
TimeoutStopSec=30

[Install]
WantedBy=default.target
```

```sh
systemctl --user daemon-reload
systemctl --user enable --now quicksilver.service
systemctl --user status quicksilver.service
journalctl --user -u quicksilver -n 50
```

- `Restart=on-failure`는 비정상 종료에만 재기동한다. `systemctl --user restart quicksilver.service`는 `SIGTERM`을 보내고, 서버는 위 종료 경로를 통해 안전하게 내려간다.
- `tokens.edn`과 `server.env`는 각각 `600` 권한으로 두고, `QS_AUTH_TOKENS_FILE`은 저장소 밖 시크릿 경로를 가리켜야 한다. `dev-auth-init`의 `.local/auth`는 로컬 개발 전용이다.
- `ExecStart`가 사용하는 `bash`, `clojure`, `bb`, `just`가 `PATH`에 있어야 한다. mise shims 경로는 설치 방식에 맞게 조정한다.

## 9. systemd 백업·드릴 타이머

백업과 드릴은 `:admin` 토큰이 필요하다. 토큰 원문은 서버의 `tokens.edn`에 넣지 않고, `~/.config/quicksilver/backup.env`(권한 `600`)처럼 별도 파일에 두어 CLI에만 전달한다. 서버 `tokens.edn`에는 `:token/sha256`만 남는다.

```ini
# ~/.config/quicksilver/backup.env
QS_URL=http://127.0.0.1:18081
QS_TOKEN=<:admin 원문 토큰>
```

```ini
# ~/.config/systemd/user/quicksilver-backup.service
[Unit]
Description=Quicksilver live backup and restore drill
After=quicksilver.service
Requires=quicksilver.service

[Service]
Type=oneshot
WorkingDirectory=/home/USER/quicksilver
Environment=PATH=/home/USER/.local/share/mise/shims:/usr/local/bin:/usr/bin:/bin
EnvironmentFile=/home/USER/.config/quicksilver/backup.env
ExecStart=/usr/bin/env bash -lc 'set -euo pipefail; backup_dir="$HOME/.local/state/quicksilver/backups"; install -d -m 700 "$backup_dir"; backup="$backup_dir/backup-$(date +%Y%m%dT%H%M%S%N%z).edn"; scripts/qs export -o "$backup"; just backup-drill "$backup"'
```

```ini
# ~/.config/systemd/user/quicksilver-backup.timer
[Unit]
Description=Daily Quicksilver backup and restore drill

[Timer]
OnCalendar=*-*-* 03:30:00
Persistent=true
RandomizedDelaySec=10m

[Install]
WantedBy=timers.target
```

```sh
systemctl --user daemon-reload
systemctl --user enable --now quicksilver-backup.timer
systemctl --user start quicksilver-backup.service   # 수동 1회 검증
systemctl --user list-timers quicksilver-backup.timer
journalctl --user -u quicksilver-backup -n 50
```

- `qs export -o`는 같은 이름의 파일·사이드카가 있으면 거부하므로 타임스탬프에 나노초를 쓰고, 기존 백업을 주기적으로 삭제할 때는 반드시 최신 백업의 `sha256sum -c`와 `backup-drill` 성공을 확인한 뒤 오래된 `backup-*.edn`과 `.sha256` 쌍을 함께 정리한다. 예: 30일 보관 후 `find "$HOME/.local/state/quicksilver/backups" -type f -name 'backup-*' -mtime +30 -delete`(최신 성공본을 지우지 않도록 먼저 목록 확인).
- `Persistent=true`는 호스트가 꺼져 있던 사이 놓친 타이머 실행을 다음 기동 때 보충한다. `Requires=quicksilver.service`가 실패하면 백업도 실패하므로 `systemctl --user status`와 `journalctl --user`에서 서버·백업 상태를 함께 확인한다.
- `backup.env`의 원문 토큰은 서버 설정이나 Git에 복사하지 않는다. 토큰 교체 시 `tokens.edn`의 해당 엔트리를 바꾸고 서버를 재기동한 뒤 `backup.env`도 갱신한다.

## 10. 지칭·언급 역추적과 Derived 재구축

`qs anchor`의 가변 명령과 `POST /sys/rebuild-mentions`는 **`:admin` 전용**이다. `:read`은 조회(`qs anchor ls|show`, `qs ref`)만 할 수 있고 `:append`은 가변 지칭 명령에서 `403`으로 거부된다.

```sh
export QS_URL="http://127.0.0.1:18081"
export QS_TOKEN="$ADMIN_TOKEN"
qs anchor new @aidlab AL-0014 --label "자율주행 시뮬레이터" -t robotics
qs anchor ls --status active
qs anchor show @aidlab
qs anchor desig add @aidlab --handle "@aidlab2" --primary
qs anchor desig primary <desig-uuid>
qs anchor desig retire <desig-uuid>
qs anchor archive @aidlab
qs anchor unarchive @aidlab
qs anchor merge @old @aidlab
export QS_TOKEN="$READ_TOKEN"
qs ref @aidlab
qs ref @aidlab --format tsv
qs ref @aidlab --resolve-only
```

- `qs anchor new`의 포지셔널 인자는 `@`로 시작하면 핸들, 그 외에는 코드다. 명시 `--code`·`--handle`·`--label`·`--nick`·`--uri`와 함께 쓸 수 있다. 비-UUID 대상은 `GET /q/resolve`로 먼저 해소하며 `:not-found`·`:ambiguous`이면 `/cmd/*`를 호출하지 않고 종료 `1`한다. 가변 명령은 오프라인 스풀(`exit 3`)로 전환되지 않는다.
- `qs ref`는 선기록 후앵커(`Capture-first`)를 포함해 `:log/mention-keys`로 역추적한다. 앵커 병합 시 원소속 지칭을 퇴역 처리하므로 `qs ref @old`는 리다이렉트 안내와 함께 병합 대상의 기록을 보여준다. 핸들이 다른 앵커에 재할당된 경우에는 `:log/at`과 소유 구간으로 과거 기록을 분리한다.
- `:log/mention-keys`는 Derived 인덱스다. `qs export`의 Primary `.edn`에는 포함되지 않으며 `just restore`·`import-edn!`이 본문에서 자동 재생성한다. 추출 규칙을 바꾸거나 인덱스가 오래된 것으로 의심될 때는 `:admin`으로 다음을 실행해 차분만 갱신한다.

```sh
curl -fsS -X POST \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H "Accept: application/edn" \
  "$QS_URL/sys/rebuild-mentions"
# {:ok true :data {:scanned N :updated M} :meta {:tx-id ...}}
```

- 본문 언급 추출은 URL과 이메일을 배제하고, 한국어 조사·문장부호로 경계를 나눈다. `@handle`은 활성 지칭 규칙으로, 코드는 **원문 대문자**이면서 숫자나 구분자(`-`/`_`)를 포함한 유연한 `:code`만 색인한다. 따라서 소문자 산문(`utf-8`, `sha-256`, `v1`)과 URL 안의 `TX-99`는 역추적 대상이 아니다.

## 11. 시야 점검과 TTT 전환 운영

`qs horizon`은 저장소의 앵커·TTT 사실과 TX-026 언급 역추적을 서버에서 읽어 `:lens/work`(기본)·`:lens/review`·`:lens/all`의 순수 시야를 보여 준다. 이 명령은 DB에 쓰지 않으며, `--all`은 숨겨진 행까지 보여 주고 `--include-archived`의 기본값은 `true`다. `--as-of`는 RFC3339로 미래·과거 시점의 시야를 미리 계산할 수 있다.

```sh
export QS_URL="http://127.0.0.1:18081"
export QS_TOKEN="$READ_TOKEN"
qs horizon --lens work
qs horizon --lens review --as-of 2027-01-08T00:00:00Z
qs horizon --lens work --format tsv   # 7열: tier, sign, state, idle, due, flags, id
qs ttt queue --as-of 2027-01-11T00:00:00Z
qs ttt show @aidlab --format edn
```

시야의 `pretty` 헤더는 lens, visible/total, focus WIP/한도와 `[OVERFLOW]`, flagged 수를 표시한다. 각 행은 `[tier] 표시기호 상태 idle Nd due Md !flag...` 형식이다. WIP 한도는 설정된 렌즈에만 적용되고, 투영의 `:zombie`·`:cooling`·`:stale`·`:expiring-soon`은 저장 상태를 바꾸지 않는 읽기 플래그다.

TTT를 변경하는 명령은 모두 `:admin` 전용이다. 핸들 같은 비-UUID 대상은 먼저 서버에서 정본 앵커로 해소하며, 해소에 실패하면 변경 요청을 보내지 않는다. 가변 명령은 오프라인 스풀에 적재하지 않는다.

```sh
export QS_TOKEN="$ADMIN_TOKEN"
qs ttt set @aidlab --state active --rule effort
qs ttt snooze @old-proj --until 2027-01-10
qs ttt move @aidlab inbox --rule manual
qs ttt touch @aidlab
qs ttt seal @aidlab
qs ttt move @aidlab active            # 409: 명시 --unseal 필요
qs ttt unseal @aidlab --to active
```

- `--rule`은 `effort`/`manual` 축약을 `:rule/effort`/`:rule/manual`로 정규화한다. `--until YYYY-MM-DD`는 설정 `:tz`(없으면 시스템 TZ)의 로컬 자정을 UTC Instant로 확장하고, 시간대가 붙은 RFC3339는 그대로 검증해 전달한다. `:snoozed`은 미래의 `--until`이 필수다.
- `qs ttt tick`은 **기본 미리보기**다. `[DRY-RUN]` 배너와 `:checked`/`:transitioned`/`:extended`/항목 계획만 출력하며 DB와 언급 보호 계산을 변경하지 않는다. 실제 전이는 `--apply`를 명시했을 때만 수행한다. `--as-of`는 미리보기와 적용 모두에서 허용된다.
- Janitor는 큐의 도래 항목을 1홉씩 평가한다. 유휴 만료 원인에 최근 언급이 있으면 `:extend`로 `touched-at`을 언급 시각까지 올리고 보관을 미룬다. `:sealed`·`:archived` 및 병합 앵커는 보호되며, 종단 상태로 들어간 일정의 `:ttt/due-at`은 물리 철회된다.

```sh
qs ttt tick --as-of 2027-01-11T00:00:00Z
qs ttt tick --apply --as-of 2027-01-11T00:00:00Z
qs ttt recompute
qs export -o "$HOME/backups/quicksilver-$(date -u +%Y%m%dT%H%M%SZ).edn"
```

`recompute`는 현재 규칙표와 정본 사실의 차분으로 Derived `:ttt/due-at`만 갱신하고 `{:scanned N :updated M}`를 반환한다. `qs export`의 Primary 스냅샷에는 `:ttts` 정본만 담고 `:ttt/due-at`은 절대 쓰지 않는다. 복원 시 AVET 큐는 자동 다시 계산되며, 복원 뒤에는 `just backup-drill`과 위 `qs horizon`·`qs ttt queue`로 큐 생존을 확인한다.

## 12. Aux EVT 적재·GC와 오프라인 아카이브

Aux `:evt/*`는 비인간 실행 기록이다. HTTP가 정본 경로이며 `:append`는 불변 적재만, `:admin`은 pin·GC·오프라인 도구를 사용한다. `:evt/refs`의 UUID는 앵커 UUID다.

```sh
export QS_URL="http://127.0.0.1:18081"
# 시뮬레이터·크론은 :append 토큰만 사용한다.
export QS_TOKEN="$APPEND_TOKEN"
qs evt add --kind sim/run-finished --source aix-408-42 \
  --summary "simulation run finished" \
  --ref 019c5000-0000-7000-8000-000000000001 --dedupe-key run-001
qs evt add --kind diag/sil-crash --source cron --summary "nightly check failed"
# 동일 kind/source/dedupe-key는 새 이벤트를 만들지 않고 skipped 1을 반환한다.
```

- `--ref`가 UUID이면 CLI는 `GET /q/resolve`를 호출하지 않고 바로 `POST /cmd/evt`로 보낸다. 따라서 `:append` 전용 토큰으로도 동작한다. `@handle` 같은 비-UUID 참조는 먼저 해소해야 하므로 `:read` 권한이 필요하며, 해소에 실패하면 `/cmd/*`를 호출하지 않고 종료 `1`한다.
- `qs evt add`는 오프라인 스풀을 사용하지 않는다. 연결 실패·`5xx`도 종료 `1`이며 `qs add`의 종료 `3`과 다르다.
- 조회는 `:read`, pin·unpin·gc는 `:admin` 전용이다. `qs evt ls --format tsv`는 `at`, `kind`, `source`, `pinned`, `summary`, `evt_id`의 6열이다.

```sh
export QS_TOKEN="$READ_TOKEN"
qs evt ls --kind-ns sim --format tsv
qs evt ls --ref @aidlab --format edn
qs evt show <evt-uuid> --format edn
export QS_TOKEN="$ADMIN_TOKEN"
qs evt pin <evt-uuid>
qs evt unpin <evt-uuid>
qs evt gc                  # [DRY-RUN], DB 변경 없음
qs evt gc --apply          # :none 만료 이벤트 삭제; :zst 는 archive-required 보류
qs evt gc --apply --purge-archived
```

### 라이브 GC와 로컬 DB 도구의 LMDB 잠금

`qs evt gc`는 서버가 `QS_DB_PATH`의 Datalevin/LMDB를 연 상태에서 HTTP `:admin` 요청으로 GC를 수행하므로 서버를 중지하지 않아도 된다. 반면 `just evt-archive`·`just evt-import`·`just evt-gc`는 `backup.clj`와 같은 **로컬 DB 직접 오픈 도구**이며, Datalevin/LMDB의 단일 쓰기 잠금을 잡는다. 서버가 같은 DB를 열고 있으면 실행하지 않는다. 라이브 상태의 GC는 `qs evt gc`, 오프라인 아카이브·복원·대량 purge는 서버를 `SIGTERM`으로 정지한 유지보수 창구에서 `just evt-*`를 사용한다. `just evt-verify`는 DB를 열지 않으므로 언제든 실행할 수 있다.

```sh
# 유지보수 창구: 서버 정지 후 로컬 DB 직접 조작
systemctl --user stop quicksilver.service
db="${QS_DB_PATH:-${XDG_DATA_HOME:-$HOME/.local/share}/quicksilver/db}"
backup_dir="$HOME/.local/state/quicksilver/evt-archives"
install -d -m 700 "$backup_dir"
archive="$backup_dir/aux-$(date +%Y%m%dT%H%M%S%N%z).edn.zst"
just evt-archive "$archive" --db "$db" --force
just evt-verify "$archive" --require-checksum
# 보관된 :zst 이벤트를 정리할 때만 --purge-archived를 쓴다.
just evt-gc --db "$db" --apply --purge-archived
# 새 빈 DB 또는 별도 복원 DB에 멱등 적재한다. 두 번째 실행은 inserted 0.
just evt-import "$archive" --db "$HOME/.local/state/quicksilver/evt-restored-db" --require-checksum
just evt-import "$archive" --db "$HOME/.local/state/quicksilver/evt-restored-db" --require-checksum
systemctl --user start quicksilver.service
```

- `--db`를 생략하면 `QS_DB_PATH` → `$XDG_DATA_HOME/quicksilver/db` → `$HOME/.local/share/quicksilver/db` 순으로 해석한다. `.edn.zst`와 `.sha256`은 기본 권한 `600`으로 게시된다. 기존 파일은 `--force` 없이 덮어쓰지 않는다.
- `just evt-gc`의 기본은 `[DRY-RUN]`이다. `--apply`에서도 `:zst` 이벤트는 `--purge-archived` 없이 삭제되지 않으며, 아카이브가 없는데 `--purge-archived`를 쓰면 보존 정책을 무시하고 삭제하는 것이므로 먼저 `just evt-archive`·`evt-verify`가 성공한 뒤에만 사용한다.
- `just evt-archive`·`evt-import`·`evt-gc`는 종료 코드 `0` 성공, `1` DB·검증·파일 실패, `2` 인자 오류다. `just evt-import`의 두 번째 실행은 동일 이벤트 ID를 스킵해 `inserted 0`을 출력한다.

### systemd Aux GC·아카이브 타이머 예시

실시간 GC는 HTTP로 서버를 깨우지 않고 수행할 수 있다. `backup.env`와 같은 별도 `600` 환경 파일에 `:admin` 원문 토큰을 둔다.

```ini
# ~/.config/quicksilver/evt-gc.env
QS_URL=http://127.0.0.1:18081
QS_TOKEN=<:admin 원문 토큰>
```

```ini
# ~/.config/systemd/user/quicksilver-evt-gc.service
[Unit]
Description=Quicksilver live Aux event GC
After=quicksilver.service
Requires=quicksilver.service

[Service]
Type=oneshot
WorkingDirectory=/home/USER/quicksilver
Environment=PATH=/home/USER/.local/share/mise/shims:/usr/local/bin:/usr/bin:/bin
EnvironmentFile=/home/USER/.config/quicksilver/evt-gc.env
ExecStart=/usr/bin/env bash -lc 'scripts/qs evt gc --apply'
```

```ini
# ~/.config/systemd/user/quicksilver-evt-gc.timer
[Unit]
Description=Daily Quicksilver Aux event GC

[Timer]
OnCalendar=*-*-* 04:10:00
Persistent=true
RandomizedDelaySec=5m

[Install]
WantedBy=timers.target
```

오프라인 아카이브는 로컬 LMDB 잠금을 위해 서버를 잠시 정지한다. 아래 타이머는 주간 유지보수 창구용이며, 실행 중 실패하더라도 `trap`이 서버를 다시 올린다. 초기 정지는 `quicksilver.service`가 정상 기동 중이고 `systemctl --user`에 접근 가능한 세션에서 시험한다.

```ini
# ~/.config/systemd/user/quicksilver-evt-archive.service
[Unit]
Description=Quicksilver offline Aux archive and verified purge
After=network.target

[Service]
Type=oneshot
WorkingDirectory=/home/USER/quicksilver
Environment=PATH=/home/USER/.local/share/mise/shims:/usr/local/bin:/usr/bin:/bin
EnvironmentFile=/home/USER/.config/quicksilver/server.env
ExecStart=/usr/bin/env bash -lc 'set -euo pipefail; trap "systemctl --user start quicksilver.service" EXIT; systemctl --user stop quicksilver.service; archive_dir="$HOME/.local/state/quicksilver/evt-archives"; install -d -m 700 "$archive_dir"; archive="$archive_dir/aux-$(date +%Y%m%dT%H%M%S%N%z).edn.zst"; just evt-archive "$archive"; just evt-verify "$archive" --require-checksum; just evt-gc --apply --purge-archived'
```

```ini
# ~/.config/systemd/user/quicksilver-evt-archive.timer
[Unit]
Description=Weekly Quicksilver offline Aux archive

[Timer]
OnCalendar=Sun *-*-* 03:40:00
Persistent=true
RandomizedDelaySec=5m

[Install]
WantedBy=timers.target
```

```sh
systemctl --user daemon-reload
systemctl --user enable --now quicksilver-evt-gc.timer
systemctl --user enable --now quicksilver-evt-archive.timer
systemctl --user list-timers 'quicksilver-evt-*'
journalctl --user -u quicksilver-evt-gc -n 50
journalctl --user -u quicksilver-evt-archive -n 50
```

- 두 타이머를 같은 시각에 겹치지 않게 둔다. GC 타이머는 HTTP만 사용하고, 아카이브 타이머는 서버를 정지시키므로 주간 창구 밖에서는 수동으로 실행하지 않는다. `quicksilver-evt-archive.service`가 비정상 종료되어 서버가 내려간 경우에는 `systemctl --user start quicksilver.service`를 먼저 확인한다.
- 아카이브 파일 보관 기간·복제 정책과 `evt-gc --purge-archived` 시점은 운영 정책으로 정한다. 최신 아카이브의 `just evt-verify ... --require-checksum`과 복원 드릴이 성공하기 전에는 이전 `.edn.zst`·`.sha256` 쌍을 삭제하지 않는다.

## 13. 웹 워크벤치 미리보기·세션 게이트웨이·검증

웹 클라이언트는 M4 HTTP API만 소비한다. 빌드 산출물은 `projects/web/dist/`이며, 공개·프리뷰는 same-origin Node 세션 게이트웨이([ADR-0014](adr/ADR-0014-web-session-gateway-and-single-port-entrypoints.md)) 하나로 정적 웹과 API 엔트리포인트를 함께 제공한다. 같은 포트에서 `/` 웹, `/web/session`, `/q`·`/cmd`·`/sys` 브라우저 BFF, `/.api` M4 native bearer API를 분리한다. 브라우저 코드에 서버 주소나 토큰을 번들하지 않는다. `/q`·`/cmd`·`/sys` BFF 요청은 세션의 read/append 자격만 사용하고 admin 토큰은 로그인에서 거부한다. admin이 필요한 M4 native 명령은 `/.api`의 bearer로만 수행한다.

### 13.1 로컬 미리보기

```sh
mise x -- just web-install
mise x -- just web-dev
```

**단일 공개 포트 disposable 미리보기**

```sh
QS_PREVIEW_PUBLIC_ORIGIN=https://qs.example.ts.net scripts/preview-web.sh start
scripts/preview-web.sh status
scripts/preview-web.sh stop
```

- `preview-web.sh`는 M4 백엔드(18082)와 웹 세션 게이트웨이(18081)를 한 쌍으로 띄운다. 공개 포트는 18081 하나이며 백엔드 18082는 공개하지 않는다. 테스트/운영은 같은 origin·DB·토큰·서비스 워커를 동시에 공유하지 않는다.
- 게이트웨이 URL은 `/` 웹, `/web/session` 로그인/로그아웃/상태, `/q`·`/cmd`·`/sys` 브라우저 BFF, `/.api` 기존 M4 bearer API다. CLI/TUI는 `QS_URL=https://<host>/.api`를 쓴다.
- 세션은 서버 메모리 HttpOnly 쿠키(`__Host-qs_session`, HTTPS)와 세션별 CSRF다. 새로고침·앱 재개에는 유지되고 게이트웨이 재시작·로그아웃 시 다시 인증한다. admin 토큰은 로그인에서 거부된다.

- 기본 웹 주소는 `http://127.0.0.1:4173`, API 프록시 기본값은 `http://127.0.0.1:18081`이다.
- 다른 서버 포트는 `QS_API_ORIGIN=http://127.0.0.1:18082`로 지정한다. `QS_WEB_HOST=0.0.0.0`은 사설 LAN/Tailnet에서만 사용하고 공개 HTTP 노출은 하지 않는다.
- 게이트웨이는 `/web`·`/.api`를 제외한 BFF `/sys`·`/q`·`/cmd`를 세션 자격으로 API에 프록시한다. 캐시는 `no-store`/`no-cache`이며 개인 응답을 정적 캐시에 남기지 않는다. admin 전용 M4 경로는 세션에 admin이 없으므로 실패하며, 운영 명령은 native `/.api` bearer로만 한다.
- 기본 진입 화면은 Today이며 `?view=capture` 또는 하단/활동 막대의 Capture로 기록 화면을 연다. Today는 읽기 토큰만 있으면 날짜별 기록을 조회한다. `?view=resume` 또는 Resume으로 기록된 재개 지점을 본다.
- Planning 후보·가용 구간·예상 소요·지식 판단은 실험 표면이다. Today에는 후보 카드를 두지 않고, titlebar의 **실험** 또는 `?view=lab`으로 명시 진입한다. `가상 예시`는 실제 개인 일정이 아니다. 후보 상태는 규칙상 평가일 뿐 저장된 계획·채택·수행이 아니며, `기록 남기기`는 Capture로 이동해 실제 소요·결과·재개 메모를 선택 기록에 남긴다. `:log/props`의 M5 planning 키는 [계약](contracts.md#221-m5-후보-실행재개-props-tx-034)을 따른다.
- 브라우저에서 연결 설정을 열고 **읽기 토큰**과 **추가 토큰**을 각각 입력한다. 토큰은 로그인 요청으로 게이트웨이에만 전달되고 서버 메모리 세션에 보관되며 브라우저 스토리지·URL·DOM·SW에 남지 않는다. 기본 **이 브라우저에서 로그인 유지**는 90일 Max-Age 쿠키이고 브라우저 프로세스 전체를 재시작해도 유지된다. 체크를 해제한 `이번만`은 브라우저 세션 쿠키이며 Chrome 자체를 완전히 종료하면 사라진다. 연결 설정은 현재 세션 유형을 표시한다. admin 토큰은 입력하지 않는다.

### 13.2 릴리스 빌드와 테스트

```sh
mise x -- just web-build
mise x -- just web-test-cljs
mise x -- just web-test-browser
```

- `web-test-cljs`는 shadow-cljs Node 테스트로 `components/id`·`components/log`·`components/planning`의 JavaScript 시간·UUID·정렬·판정 분기를 확인한다.
- `web-test`는 `tool/session-gateway.test.mjs`도 실행한다. 게이트웨이 단위 테스트는 역할/admin 거부, 쿠키 속성, CSRF/Origin, `/.api` bearer 투명성, 세션 TTL·재시작을 확인한다.
- `web-test-browser`는 임시 DB·임시 인증 토큰·임시 API 서버·임시 게이트웨이를 고유 포트와 `mkdtemp` 실행 디렉터리로 띄우고 Playwright를 실행한다. 실행마다 고유 임시 자격 증명을 생성하므로 저장소에 시크릿을 커밋하지 않는다. 테스트는 공개 18081·운영 DB·운영 프로세스와 겹치지 않는다.
- Playwright는 Capture/Today/Resume/후보·Resume, 5 viewport, IME·포커스, 401/403/연결 실패·ACK 유실, 브라우저 탭·서버 오류를 실제 HTTP로 확인한다. TX-036 PWA 테스트는 manifest·아이콘·서비스 워커 정적 셸, 오프라인 재열기, 자정 전 기록→앱 닫기→다음 날 인증, 로컬 IndexedDB 실패, 5xx 재시도, 멀티탭 ACK, 서비스 워커 갱신 후 큐 보존을 추가로 확인한다. TX-037 탐색 테스트는 Calendar Day/Week·소급·체크포인트·빈 날짜·부분 실패·늦은 응답, Effort의 앵커 상세·모호 후보·병합/퇴역, Horizon 렌즈·읽기 전용 TTT 큐, 기록→앵커→관련 기록→원래 날짜 복귀, 5 viewport, 읽기 토큰 없음 상태를 확인한다.
- 이 환경의 Chromium이 처음이면 `cd projects/web && mise x -- npx playwright install chromium`으로 브라우저를 설치한다. Linux에서 시스템 라이브러리가 부족하면 같은 명령에 `--with-deps`를 사용한다. 실제 스마트폰·공개 HTTPS 검증은 별도다.

### 13.3 TLS same-origin 단일 공개 포트 세션 게이트웨이

프리뷰/운영에서 공개하는 것은 Tailscale Serve 하나와 게이트웨이 포트 18081 하나다. 게이트웨이가 TLS 뒤에서 웹 정적 파일, 세션, BFF, native API를 분리 서빙하므로 Caddy 같은 별도 정적+API 리버스 프록시를 같은 origin에 겹쳐 두지 않는다. 기존 정적/프록시 조합은 로컬 dev 용도로만 남긴다.

```sh
QS_PREVIEW_PUBLIC_ORIGIN=https://qs.<tailnet>.ts.net scripts/preview-web.sh start
tailscale serve --bg 18081
# URL: https://qs.<tailnet>.ts.net/
```

- 게이트웨이는 `QS_PUBLIC_ORIGIN`에 맞춰 `__Host-qs_session` Secure 쿠키, Origin 검증, `no-store`, CORS 미제공을 적용한다. 백엔드 18082·DB·tokens·`.local/`은 공개하지 않는다.
- 웹 포트 하나만 공개한다. `/`는 웹, `/web/session`은 세션, `/q`·`/cmd`·`/sys`는 세션 BFF, `/.api`는 기존 M4 bearer API다. native CLI/TUI는 `QS_URL=https://<host>/.api`를 쓰고 브라우저와 bearer/쿠키를 섞지 않는다.
- `/.api`는 쿠키를 무시하고, BFF는 `Authorization`을 무시한다. admin 토큰은 브라우저 로그인에서 거부된다. `/sys` BFF도 세션의 read/append 자격만 가지므로 admin 전용 작업은 native `/.api`의 admin bearer로만 수행한다. 관리자 플레인을 더 물리적으로 분리하려면 `/sys` BFF를 native 전용으로 좁히는 별도 ADR/사용자 결정이 필요하다.
- 테스트 자동화는 공개 포트·운영 origin·운영 DB를 쓰지 않는다. 같은 origin에서 테스트와 운영을 동시에 띄워 쿠키·SW·DB를 섞지 않는다.
- HTTPS가 없거나 사설 Tailnet/루프백을 벗어나는 HTTP 공개는 하지 않는다. 공개 터널·포트 포워딩·평문 공개를 추가하지 않는다.

### 13.4 PWA 설치·오프라인 Pocket Capture

**빌드와 미리보기**

```sh
mise x -- just web-build
cd projects/web && mise x -- npm run preview
```

- 빌드는 `projects/web/dist/`에 `manifest.webmanifest`, `icons/`, `sw.js`, `version.json`, 버전 쿼리가 붙은 CSS/JS를 조립한다. 서비스 워커 캐시 이름과 precache 목록은 빌드 해시로 생성된다.
- `web-dev`는 개발용 서비스 워커를 생성하지만 HMR 자산은 서비스 워커 캐시에 남을 수 있다. PWA 설치·오프라인 검증은 `web-build` 뒤 `preview`를 사용한다.
- PWA는 HTTPS 또는 `localhost`/`127.0.0.1`의 보안 문맥에서만 동작한다. 사설 LAN HTTP·공개 HTTP에서는 설치·오프라인을 기대하지 않는다. 공개 운영은 TLS 세션 게이트웨이 뒤에 둔다.
- 설치 전에 한 번 온라인으로 로드해 서비스 워커가 설치되어야 한다. 브라우저 개발자 도구의 Application→Service Workers에서 활성화와 캐시를 확인할 수 있다.

**설치**

1. 지원 브라우저(예: Chrome/Edge Android·데스크톱)로 빌드된 같은 origin을 연다.
2. 주소창의 설치 아이콘 또는 메뉴의 **앱 설치 / Install app**을 선택한다. 브라우저가 manifest와 서비스 워커를 확인한다.
3. 홈 화면/앱 목록의 Capture 바로가기는 `/?view=capture`를 열고 Capture 입력에 포커스를 둔다. Today 아이콘은 `/?view=today`로 시작한다. 그 밖의 앱 기기는 브라우저의 홈 화면 추가를 사용할 수 있지만 설치 UX는 브라우저별로 다르다.
4. 최초 로그인으로 읽기/추가 토큰을 세션에 연결하면 Today/Resume 조회까지 사용한다. 세션은 게이트웨이 재시작 전까지 유지된다. 오프라인 한 줄 작성은 토큰 없이도 가능하고, 추가 토큰은 서버 전송 시 필요하다.

**오프라인 기록·복구**

- 온라인으로 한 번 로드한 뒤 네트워크가 끊겨도 정적 셸은 서비스 워커 캐시에서 부팅된다. Topbar는 `오프라인`을 표시한다. API 응답 캐시 기반의 오프라인 Today/Resume 조회는 의도적으로 제공하지 않는다.
- Capture 제출은 UUIDv7·시각·시간대·본문·선택 props를 고정하고 IndexedDB 트랜잭션 완료 뒤 **이 기기에 저장됨**을 표시한다. 이 시점에 초안은 서버 ACK까지 남고, 서버가 201 inserted 또는 200 skipped(빈 entries 허용)를 확인하면 같은 제출일 때만 초안을 비운다.
- 대기열은 Capture 화면의 **이 기기의 대기열**과 기록 nav 배지에서 확인한다. 각 항목은 저장됨/전송 중/자동 재시도/재인증 필요/전송 보류와 오류·다시 시도·대기열 삭제를 제공한다. 401/403은 자동 재시도를 멈추고 연결 설정에서 재인증한 뒤 같은 항목을 다시 보낸다. 다른 4xx는 원문과 오류를 보존한다.
- 네트워크 단절·타임아웃·5xx는 자동 3회와 수동 재시도를 제공한다. 앱을 닫으면 초안 입력값은 사라질 수 있지만 IndexedDB 항목은 남는다. 같은 origin의 다른 탭은 BroadcastChannel로 ACK를 받아 자신의 같은 항목 초안을 정리한다.
- 서비스 워커 갱신·앱 재시작 뒤에도 대기열은 남는다. `sw.js` 갱신은 정적 캐시만 교체하며 IndexedDB를 지우지 않는다. `/web`·`/.api`·`/q`·`/cmd`·non-GET API 응답은 캐시하지 않는다. 새 버전을 배포한 뒤에는 게이트웨이 정적 `current`를 갱신하고 앱을 한 번 새로고침해 새 셸을 받는다.
- 사이트 데이터·앱 데이터·기기 데이터를 삭제하거나 시크릿 모드를 종료하면 아직 서버가 확인하지 않은 대기 항목이 사라질 수 있다. UI에도 이 위험을 표시한다. 대기열 삭제 버튼은 사용자가 명시적으로 항목을 버리는 경우에만 사용한다.
- Playwright는 360/412 등 모바일 폭에서 하단 56px+safe area와 44px 터치 목표를 확인한다. 실제 스마트폰의 설치·홈 화면 바로가기·IME·safe area·백그라운드 종료는 **미검증**이며, 이 문서의 절차는 데스크톱 Chromium 에뮬레이션과 서비스 워커 테스트로 확인한 범위다.

### 13.5 Calendar·Effort·Horizon 읽기 탐색

`Calendar`·`Effort`·`Horizon`은 Today·Capture·Resume와 같은 Life 사실을 다른 관점에서 읽는 M5 화면이다. M4의 기존 읽기 API만 사용하고 서버·DB·인증·CLI·TUI 계약을 바꾸지 않는다. 웹은 admin 토큰을 받지 않으며, 탐색 화면 어디에도 앵커 병합·보관·TTT 변경·분류 명령이 없다.

- **Calendar:** 상단 도구 모음에서 Day/Week, 이전/다음, 날짜, 오늘, 새로고침을 제공한다. Week는 선택한 현지 날짜의 월요일–일요일을 일곱 `/q/day` 요청으로 조회한다. 주 경계는 현지 날짜 기준이며 일부 날짜 요청이 실패하면 성공한 날짜를 유지하고 실패한 날짜 카드와 재시도 안내를 보여준다. 날짜를 바꾼 뒤 도착한 이전 응답은 요청 ID로 버린다. 소급 기록은 발생일·적재일을 함께 표시하고 체크포인트를 별도로 표시한다. 빈 날짜는 "기록 없음"으로만 표시하며 가용 시간으로 해석하지 않는다.
- **Effort:** 검색 입력은 `@handle` 또는 `CODE` 같은 지칭을 받는다. `/q/resolve` 결과가 모호하면 후보를 나열하고 사용자가 고른 뒤에만 상세를 조회한다. 앵커 상세는 상태·태그·대표/퇴역 지칭·병합 이전 출처·해석 출처·리다이렉트 체인과 `/q/refs` 관련 기록(최대 200건)을 보여준다. 병합된 앵커는 병합 대상과 "병합됨" 상태를 유지한다. 목록 응답 `/q/anchors`에는 지칭이 없으므로 선택 전 항목은 UUID로 표시하고, 선택한 앵커의 기존 지칭은 상세에서 보여준다. 웹에는 앵커 병합·보관·TTT·분류 명령이 없다.
- **Horizon:** `작업`·`검토`·`전체` 렌즈를 전환하면 `/q/horizon?lens=`을 다시 읽는다. 항목은 서버의 tier·rank·state·rule·flags·idle/age/due만 표시한다. `/q/ttt/queue`는 "임박한 TTT"로 표시하되 읽기 전용이고, admin 명령·전이·마감 조정·외부 캘린더 연동을 제공하지 않는다. 도래한 작업이 없으면 빈 상태를 표시한다.
- **선택 복귀:** Calendar에서 기록을 선택하면 상세가 전체 목록 끝이 아니라 선택 행 바로 뒤에 열리고 본문에서 파생한 앵커 지칭 버튼을 보여준다. 그 버튼으로 Effort에 가면 원래 날짜와 선택한 기록이 세션에 남는다. Effort의 관련 기록에서 "Calendar에서 보기"를 누르거나 "원래 날짜로 돌아가기"를 누르면 Calendar가 같은 날짜를 다시 읽고 실제 선택 행으로 스크롤·포커스한다. 같은 primary 로그가 주간에 발생·적재 두 출현으로 있으면 client view-day/facet 키로 선택 행을 구분한다. Calendar `오늘`은 자정 이후 host의 현재 현지 날짜를 다시 계산한다. 새로고침하면 선택·복귀 상태는 사라지지만 날짜와 기록은 서버에서 다시 얻는다.
- **현재 지칭:** Calendar·Effort의 앵커 연결은 현재 `/q/resolve`·`/q/refs` 해석만 따르며 UI에서 현재 지칭 해석임을 표시한다. 기록 당시 대상·소유 관계를 확정하지 않고 과거 identity 엔진·새 경로를 추가하지 않는다.
- **내비게이션:** 데스크톱·태블릿 활동 막대는 Today·Capture·Resume·Calendar·Effort·Horizon 여섯 목적지다. 데스크톱은 260px 보조 사이드바와 760px 읽기 폭을 유지한다. 태블릿 보조 사이드바는 `layout-spec`의 drawer(92vw, 최대 360px) overlay이며 titlebar aria 상태·backdrop·Escape가 실제 기하와 일치한다. 모바일은 상단 Calendar·Effort·Horizon 전환(44px)과 하단 Today·Capture·Resume(56px+safe area) 세 동작을 함께 쓴다. Timeline은 Today 안에 머물고 Atlas는 표시하지 않는다.
- **자격:** 탐색 API는 모두 `:read` 자격이 필요하다. 읽기 토큰이 없으면 Calendar·Effort·Horizon 각각 "읽기 토큰이 필요합니다" 안내와 연결 설정만 보여주고 `/q` 요청을 보내지 않는다. 자격은 브라우저 탭 메모리에 두지 않고 게이트웨이 세션 쿠키로만 운반한다. 연결 설정의 세션 유형 표시로 기억된 90일 세션과 `이번만` 브라우저 세션 쿠키를 구분한다.
- **검증:** `mise x -- just web-test`가 실제 disposable 백엔드에서 Day/Week·소급·체크포인트·빈 날짜·부분 실패·늦은 응답, 모호한 후보·병합·퇴역·not-found, Horizon 렌즈·읽기 전용 TTT 큐, 기록→앵커→관련 기록→날짜 복귀와 포커스, 5 viewport를 확인한다. 앵커·TTT fixture를 준비할 때만 `/tmp/qs-web-e2e`의 테스트 전용 admin 토큰을 사용하며 브라우저 앱에는 넣지 않는다. 실제 스마트폰 HTTPS·SSH PTY 실측은 별도 미검증이다.

## 14. Go TUI (`qs-tui`)

`qs-tui`는 Polylith 외부의 독립 Go 모듈([`native/tui`](../native/tui/README.md))이다. 기존 M4 HTTP/EDN API만 소비하며 서버·DB·Polylith 브릭을 바꾸지 않는다. Go에 계획 판정을 복제하지 않는다. Go 1.27.5는 `mise.toml`로 고정한다.

### 14.1 빌드·실행

```sh
mise x -- just tui-test
mise x -- just tui-check
mise x -- just tui-build
mise x -- just tui
```

- `tui-build`는 `native/tui/qs-tui` 실행 파일을 만든다. 산출물은 `.gitignore` 대상이다.
- TUI는 터미널에서만 실행한다. Bubble Tea 대체 화면을 사용하고 정상 종료·`Ctrl+C`에서 커서와 화면을 복원한다.
- `--version`·`--help`는 TUI를 열지 않는다. 토큰은 어떤 flag로도 받지 않는다.

### 14.2 설정과 자격

설정 우선순위는 **flag > environment > config file > default**다.

| 항목 | flag | environment | config | default |
| --- | --- | --- | --- | --- |
| 서버 | `--url` | `QS_URL` | `:url` | `http://127.0.0.1:18081` |
| 표시/조회 시간대 | `--tz` | `QS_TZ` | `:tz` | 로컬 IANA 시간대 |
| config 경로 | `--config` | `QS_CONFIG` | — | `$XDG_CONFIG_HOME/quicksilver/config.edn` 또는 `$HOME/.config/quicksilver/config.edn` |

- 읽기 토큰은 `QS_READ_TOKEN`(또는 공용 fallback `QS_TOKEN`), 추가 토큰은 `QS_APPEND_TOKEN`(또는 `QS_TOKEN`)으로 분리한다. config 파일의 토큰 키는 읽지 않는다.
- Settings(`s`)에서 읽기/추가 토큰을 각각 메모리에 넣을 수 있다. `Ctrl+X`는 메모리 override를 지운다. 토큰은 설정 파일·로그·화면·오류에 기록하지 않는다.
- `QS_TOKEN` 공용 fallback은 편의용이며 최소 권한 운용에서는 역할별 변수를 쓴다.
- TUI는 오프라인 스풀·큐가 없다. 실패한 Capture는 프로세스 메모리에만 머문다.
- 서버 URL은 `http`/`https`만 허용하고 userinfo·query·fragment를 거부한다. redirect는 따라가지 않는다.

### 14.3 화면·키

| 키 | 동작 |
| --- | --- |
| `c` | Capture |
| `t` | Today / Timeline (`GET /q/today`) |
| `h` | Horizon (`GET /q/horizon?lens=...`) |
| `r` | Resume (`GET /q/logs`에서 명시적 `:planning/resume`만) |
| `s` | Settings(시간대·메모리 토큰) |
| `?` | 도움말 |
| `j` / `k` | Today/Resume 선택 이동. Horizon은 선택된 anchor를 `Enter`로 `/q/refs?id=...` 조회 |
| `Enter` | 선택한 source log 상세 보기 |
| `[` / `]` | Today 이전/다음 날 |
| `i` | `include-retroactive` 전환·재조회 |
| `l` | Horizon lens `work` / `review` / `all` |
| `Ctrl+R` | 현재 화면 재조회 |
| `Esc` | 상태 지우기, overlay/입력 닫기 |
| `Ctrl+C` | 종료와 터미널 복원 |

- 목록과 선택 본문은 분리한다. Today의 entry·checkpoint·retroactive-recorded는 서버 응답 그룹을 그대로 투영하고, 빈 날짜는 "기록 없음"으로 표시한다. 로그 본문·props는 표시 전에 terminal control/escape sequence를 제거한다.
- Capture 입력 중에는 `j`·`k`·`c`·`t`·`?`를 단축키로 가로채지 않는다. `Enter` 저장, `Ctrl+J` 줄바꿈, `Esc` 취소, `Ctrl+C`는 항상 종료다.
- Capture는 첫 `Enter`에서 UUIDv7·`at`·`tz`·본문을 고정해 EDN byte로 전송한다. 재시도는 같은 byte를 쓴다. 201 inserted, 200 skipped(빈 `:entries` 허용)을 구분하고 실패 시 본문·고정 payload를 유지한다. `Ctrl+N`은 새 UUID/timestamp로 새 초안을 만든다.
- Resume은 `:planning/resume`이 있는 로그만 재개 지점으로 본다. 나머지 `:planning/*` 키는 있는 경우만 원문 그대로 보여주며 완료·예상/실제 비교를 추론하지 않는다.
- Horizon은 서버의 tier/rank/state/rule/flags를 표시하고 다시 계산하지 않는다. `Enter`에서 선택한 anchor만 `/q/refs?id=<UUID>`로 조회한다.

### 14.4 크기·검증

- 60×20은 compact single column, 80×24는 단일 열, 120×32는 좌측 28셀 목록+본문, 160×40은 확장 목록/본문이다. Hangul/wide character를 2셀, ambiguous width는 1셀로 계산한다.
- `just tui-test`는 11개 패키지의 단위·프로그램 루프·golden transcript 테스트를 실행한다. `tui-test-race`는 `go test -race ./...`, `tui-check`는 `gofmt -l`·`go vet`·`go test`를 실행한다.
- 네 크기 golden transcript는 `native/tui/internal/app/testdata/today-*.golden`에 있으며 `UPDATE_GOLDEN=1`로 의도적으로만 갱신한다.
- 실제 M4 disposable 서버 대상 live 테스트는 `QS_LIVE_URL`·`QS_LIVE_READ_TOKEN`·`QS_LIVE_APPEND_TOKEN`(선택 `QS_LIVE_ANCHOR_ID`)을 설정해 실행한다. `TestLiveM4Responses`와 `TestLiveCaptureThroughApp`은 각각 UUID/instant/keyword/props·201/200·401/403·Today/day/Horizon/refs와 실제 앱 Capture를 검증한다. 테스트가 로그를 append하므로 운영 DB에 절대 사용하지 않는다.
- 로컬 PTY에서 compiled `qs-tui`를 실행해 대체 화면 진입, `?` 도움말, 120×32 resize, `Ctrl+C` 종료 후 alt-screen-exit·cursor-show를 확인했다. 같은 실행에서 만들어진 로그를 실제 Web Today와 `qs logs`에서 같은 UUID·본문으로 확인했다. 실제 SSH 세션·실기기 터미널·IME 조합은 **미검증**이다.


## 15. M5 최종 검증 기록

> Issue #10(H1–H4) 안정화 작업은 이 절의 최초 M5 기록 이후 진행 중이다. 최신 처리·보류·실제 기기 미검증 항목은 [Issue #10 리뷰 후속](reviews/issue-10.md)에 있으며, H4 최종 gate·백업 드릴·실제 Galaxy S24 Ultra 확인이 끝나면 이 절의 수치를 다시 갱신한다. 아래 13.3/13.4/13.5의 세션 게이트웨이·실험 표면·tablet drawer가 현재 절차다.

M5(`TX-031`~`TX-038`)의 최종 검증은 같은 작업 트리에서 다음 순서로 수행했다. 모든 수치는 최종 실행 기록이며, 이후 코드·fixture·도구 버전이 바뀌면 다시 실행한다.

```sh
mise x -- bb doctor
mise x -- clojure -M:poly info
mise x -- just check
mise x -- just web-test
mise x -- just tui-check
mise x -- just tui-test-race
mise x -- just tui-build
mise x -- just backup-drill <exported-snapshot.edn>
```

- **JVM·CLI:** `just check` 통과. JVM 12브릭 200 tests/3321 assertions, Babashka CLI 53 tests/876 assertions. clj-kondo·actionlint·cljfmt·splint·`poly check`·clj-depend 모두 0.
- **CLJS·브라우저:** `just web-test` 통과. CLJS Node 11 tests/203 assertions, Playwright 34 tests(candidate 4, capture 7, explore 10, pwa 6, today 7). 실제 disposable HTTP 백엔드에서 5 viewport, 360px 긴 앵커 지칭 줄바꿈, 늦은 응답·부분 실패, 모호 후보, 병합/퇴역, 읽기 권한 없음, 새 브라우저 Resume을 확인했다.
- **Go TUI:** `tui-check`·`tui-test-race` 통과, 11개 패키지, `go build` 성공, `qs-tui --version` 0.1.0. compiled binary를 tmux PTY에서 60×20·80×24·120×32·160×40으로 실행하고 Resume(`r`)을 캡처했다. 120×32에서 이전 날짜의 `:planning/resume "다음에는 테스트부터"` 기록(실제 소요 12분, 완료, 본문 `Resume completed …`)을 선택해 같은 source ID·Outcome·명시 props를 확인했다. 같은 기록을 새 브라우저 문맥의 Resume 테스트도 다시 읽었다.
- **백업:** disposable DB를 `qs export -o`로 16K 스냅샷으로 내보내 `just backup-drill`을 실행했다. 결과는 `Backup drill OK: logs=33 days=0`, SHA-256 체크섬. 원본 DB·운영 데이터는 사용하지 않았다.
- **도구:** `bb doctor`의 git·mise·Java·Clojure·Babashka·clj-kondo·clojure-lsp·Node·actionlint·`poly check` 모두 OK. `poly info`: 4 projects, 3 bases, 11 components, 11 interfaces.
- **스크린샷·transcript:** 360×800 Calendar 선택 상세, 412×915 Effort 앵커 상세, 768×1024 Calendar Week, 1024×768 Horizon 항목/TTT 큐, 1440×900 Calendar 선택 상세, 그리고 TUI 네 크기 Resume 캡처. 최종 보고서에 첨부하며 저장소에는 자동 생성물을 커밋하지 않는다.

실제 스마트폰의 공개 HTTPS 설치·홈 화면·IME·safe area, 실제 SSH 터미널, 외부 캘린더/Atlas는 **미검증**이다. 이 문서의 검증은 Chromium 에뮬레이션, disposable 로컬 HTTP/DB, tmux 로컬 PTY 범위다.

### 15.1 Issue #10 H4 최종 검증 (2026-12-28)

Issue #10의 H1–H4 안정화 후 최종 자동 검증을 다시 실행했다.

- `mise x -- bb doctor`: git·mise·Java·Clojure·Babashka·clj-kondo·clojure-lsp·Node·actionlint·`poly check` 모두 OK.
- `mise x -- clojure -M:poly info`: 4 projects, 3 bases, 11 components, 11 interfaces.
- `mise x -- just check`: 통과. JVM 12브릭 **205 tests / 3373 assertions**, Babashka CLI **53 / 876**. clj-kondo·actionlint·cljfmt·splint·`poly check`·clj-depend 0.
- `mise x -- just web-test`: 통과. CLJS Node **26 / 408**, gateway **3**, Playwright **52**(candidate 6, capture 8, explore 11, integrity 7, pwa 8, session 5, today 7). 새로 추가된 전체 브라우저 프로세스 재시작 세션 테스트가 기억된 세션을 확인했다.
- `mise x -- just tui-check`·`tui-test-race`·`tui-build`: Go 11개 패키지 통과, `qs-tui` 빌드. 이 샌드박스에서는 PTY 생성이 거부되어 H4에서 대화형 TUI를 다시 캡처하지 못했다. 이전 M5 PTY transcript와 테스트가 남아 있고, 서버에 도착한 실제 폰 기록은 host CLI로 확인했다.
- 백업 드릴: `.local/preview/backup-issue10-h4-20261228T005955Z.edn`을 disposable preview DB에서 native `/.api` admin bearer로 추출하고 SHA-256 검증했다. `Backup drill OK: logs=2 days=0`; SHA-256 `43699caecd7c1c60aebae0fa1a567bef1d36b0db3cdc443a21d9071fa2a56090`. 운영 DB·기존 18081 DB는 열지 않았다.
- 실제 Galaxy S24 Ultra(사용자): preview에 `hello`와 `hello airplane mode really` 두 기록을 기기에 직접 작성했다. 비행기 모드 기록이 서버에 도착했고 host CLI가 두 UUID/본문을 읽었다. 설치 PWA 창을 닫았다 열면 세션이 유지됐고, Chrome 앱 자체를 완전히 닫았다 열면 로그인 화면으로 돌아갔다. 기억된 세션 전체 브라우저 재시작 테스트는 통과했고, 연결 설정에 세션 유형 표시를 추가했다. 사용자가 `이 브라우저에서 로그인 유지`를 체크했는지 여부는 확인되지 않았으므로, `이번만`이었다면 그 동작은 설계대로다. 실제 스마트폰 한글 IME 입력·H2 실험 표면·사용자 노트북의 같은 UUID 확인은 추가 확인이 필요하다.
- 미구현/보류: R5-F(precheck/main 자원 가정 분리), native 엔드포인트 `/sys/.api` 이동과 토큰 역할 분리(사용자 제안, 별도 계약 변경), 브라우저 BFF `/sys`의 추가 권한 분리, 실제 운영 호스트 배포(별도 승인).
- 최종 preview release는 이 커밋의 `version.json` commit으로 재빌드했으며, `projects/web/current`/`dist`가 같은 release를 가리킨다.
