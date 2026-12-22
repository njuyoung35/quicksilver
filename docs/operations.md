# Quicksilver 운영 런북

이 문서는 M3(다중 기기 접속)의 토큰 준비, `qs-server.sh` 기동, Tailscale HTTPS 노출 절차를 다룬다. 인증·권한의 정본은 [핵심 계약의 인증 및 권한 계약](contracts.md#8-인증-및-권한-계약-m3)이며, 결정 근거는 [ADR-0007](adr/ADR-0007-bearer-token-auth-and-capabilities.md)에 있다.

## 1. 토큰 준비

토큰은 최소 256비트의 무작위 Opaque 문자열로 만든다. 서버에는 가능하면 원문 `:token/secret` 대신 SHA-256 해시(`:token/sha256`)만 보관한다.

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

`tokens.edn`은 토큰 엔트리 벡터다. 각 항목은 고유한 `:token/id`, `:token/role`(`:read`·`:append`·`:admin`), 그리고 `:token/secret` 또는 `:token/sha256` 중 정확히 하나를 가진다.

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

- `:token/id`는 중복되면 기동에 실패한다. `whoami`에 표시되는 기기 식별자이므로 토큰이나 해시를 ID로 쓰지 않는다.
- `:token/secret`과 `:token/sha256`을 동시에 적으면 기동에 실패한다. 평문 secret은 테스트·임시 개발에만 쓰고, 운영에서는 해시만 둔다.
- 빈 벡터 `[]`, 잘못된 EDN, 스키마 위반, 파일 누락·읽기 실패는 모두 Fail-Closed로 서버 기동을 중단한다. 무인증 모드로 폴백하지 않는다.
- 토큰 원문과 해시는 서버 로그, 오류 응답, `GET /sys/whoami`에 노출되지 않는다.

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

## 2. 서버 기동

인증을 켜려면 `QS_AUTH_TOKENS_FILE` 또는 `QS_AUTH_TOKENS_EDN` 중 하나를 지정한다. 파일 경로가 우선순위가 높으며, 둘 다 있으면 파일만 사용한다. `QS_HOST`는 Tailscale 프록시가 로컬에서 접근할 수 있도록 루프백(`127.0.0.1`)을 권장한다.

```sh
export QS_AUTH_TOKENS_FILE="$HOME/.config/quicksilver/tokens.edn"
export QS_HOST="127.0.0.1"
export QS_PORT="18081"
mise x -- just server
```

- 시작 로그에서 토큰 원문을 출력하지 않는다. `QS_AUTH_TOKENS_FILE`·`QS_AUTH_TOKENS_EDN`이 모두 없으면 서버는 무인증 개발 모드로 기동하면서 루프백 외 노출 금지 `WARN`을 출력한다.
- 두 환경변수가 모두 없을 때만 무인증 모드다. 설정을 일부라도 주었는데 잘못되었다면 서버는 기동하지 않는다.
- `scripts/qs-server.sh`는 `QS_AUTH_TOKENS_FILE`·`QS_AUTH_TOKENS_EDN`을 그대로 하위 `clojure` 프로세스에 전달한다.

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
- 토큰 교체는 새 토큰 파일을 준비하고 서버를 재기동해 반영한다. 토큰 자동 발급·회전 CLI는 제공하지 않는다.
