# 로컬 일정 챗봇 데모

기본 브랜치 `origin/develop` (`2150c43`)에서 `feature/local-chatbot-demo`로 분기했다. 기존 작업 사본의 `.DS_Store`, `.codex/` 변경은 보존했다. 서버와 앱의 `feature/local-chatbot-demo` 브랜치를 각각 원격 저장소에서 받아 사용할 수 있다. PR 병합이나 배포와는 별개다.

## 다른 PC에서 내려받기 (Windows PowerShell)

Git, Java 21, Docker Desktop을 준비하고 Docker Desktop을 실행한다. 앱 화면도 실행하려면 Node.js/npm이 필요하다. 비공개 저장소라면 두 저장소에 접근 가능한 GitHub 계정으로 인증한다.

새 작업 폴더에서 두 저장소를 받는다:

```powershell
git clone --branch feature/local-chatbot-demo https://github.com/unplan-tave/unplan-server.git
cd unplan-server
git clone --branch feature/local-chatbot-demo https://github.com/unplan-tave/unplan-app.git unplan-app-demo
```

이미 저장소가 있다면 해당 저장소에서 `git fetch origin` 후 `git switch --track origin/feature/local-chatbot-demo`를 실행한다. 로컬에 같은 브랜치가 이미 있으면 `git switch feature/local-chatbot-demo`와 `git pull --ff-only`를 사용한다. 다른 작업 중인 변경은 먼저 커밋하거나 보관한다.

서버 터미널에서 아래 빠른 실행 명령으로 서버를 띄운다. 간단한 챗봇 화면은 `http://127.0.0.1:18080/demo`다.

기존 앱 화면까지 보려면 두 번째 터미널에서:

```powershell
cd unplan-server\unplan-app-demo
npm ci --ignore-scripts
npm run demo:web
```

`http://localhost:18081/demo-login`에서 사용자 1 선택 → 홈의 **AI로 일정 관리 · DEMO**로 진입한다. 앱 실행 상세는 앱 저장소의 `docs/chatbot-demo.md`를 참조한다.

API 키(`.env.demo`)와 로컬 DB/일정은 Git으로 복사되지 않는다. 새 PC에서 키를 설정하고 데모 일정을 새로 만든다. 두 PC 사이에서 작업을 옮길 때는 변경한 각 저장소에서 커밋 후 `git push`, 다른 PC의 같은 브랜치에서 `git pull --ff-only`를 실행한다. 서버와 앱은 별도 저장소이므로 각각 처리한다.

## 빠른 실행 — Windows PowerShell

Java 21과 Docker Desktop이 필요하다. 저장소 루트에서 실행한다. Node, Python, 프론트 빌드는 필요 없다.

```powershell
# 실제 키는 이 PowerShell 세션에만 설정한다. 브라우저로 보내지 않는다.
$env:DEMO_GEMINI_API_KEY = "발급받은 Gemini API 키"
# 선택 사항 (기본 gemini-3.5-flash-lite)
$env:DEMO_GEMINI_MODEL = "gemini-3.5-flash-lite"

# 전용 PostgreSQL 기동 + 준비 대기 + Spring 실행
.\scripts\demo.ps1
```

실행 정책 때문에 `.ps1`이 차단되면 정책을 변경하지 않고 다음 명령을 직접 실행한다.

```powershell
docker compose --env-file .env.example -f compose.demo.yml up -d --wait
.\gradlew.bat bootRun '--args=--spring.profiles.active=demo --spring.config.import=optional:file:.env.demo[.properties]'
```

접속: **http://127.0.0.1:18080/demo**

macOS/Linux:

```sh
export DEMO_GEMINI_API_KEY='발급받은 Gemini API 키'
sh scripts/demo.sh
```

키가 없더라도 UI, 테스트 로그인, DB 조회는 실행된다. 자연어 요청에는 키가 없다는 오류를 표시한다. 가짜 모델을 실제 AI로 표시하는 실행 모드는 제공하지 않는다.

## 설정과 DB 분리

| 변수 | 필요 여부 | 기본값·설명 |
| --- | --- | --- |
| `DEMO_GEMINI_API_KEY` | 실제 자연어 처리 시 필수 | 서버에서만 사용 |
| `DEMO_GEMINI_MODEL` | 선택 | `gemini-3.5-flash-lite`, Function Calling 지원 모델 |
| `DEMO_PORT` | 선택 | `18080`, HTTP 기본값은 `127.0.0.1`에 바인딩 |
| `DEMO_DB_PORT` | 선택 | `55439`, Compose와 Spring에 동일하게 전달 |

환경변수 대신 Git 제외된 `.env.demo`를 만들 수 있다. `.env.example`에는 변수명·설명만 있다. 실제 키를 `.env.example`에 넣지 않는다. `.env.demo`의 예:

```properties
DEMO_GEMINI_API_KEY=발급받은키
```

스크립트는 `.env.demo`가 있으면 Compose에도 그 파일을 사용하며, 없으면 `.env.example`을 사용한다. 직접 실행할 때 `.env.demo`로 DB 포트를 바꿨다면 Compose의 `--env-file`도 `.env.demo`로 바꾼다. 기본 Compose 설정과 기존 `.env`를 가져오지 않는다. Spring 실행 인자의 `spring.config.import`는 기존 `.env` 자동 가져오기를 대체한다.

데모 프로필은 고정된 로컬 DB `unplan_chatbot_demo`, 사용자 `unplan_demo`, 비밀번호 `unplan_demo_local_only`를 사용한다. 이 비밀번호와 JWT 키는 로컬 테스트용 공개 값이다. 기존 `application-local/dev/prod.yml`, 기존 Compose 파일은 수정하지 않았다. `demo`는 `prod/dev/local`과 함께 활성화할 수 없고, 환경 검사기가 외부 DB URL 및 다른 DB 이름을 DataSource 생성 전에 거부한다.

Compose 프로젝트는 `unplan-chatbot-demo`, 생성 컨테이너는 프로젝트가 관리하고 고정 `container_name`은 없다. PostgreSQL 17은 loopback 포트와 `unplan-chatbot-demo_chatbot-data` 전용 볼륨을 사용한다. 기본 포트가 사용 중이면 두 환경변수를 바꾼다.

```powershell
$env:DEMO_PORT = "18081"
$env:DEMO_DB_PORT = "55440"
.\scripts\demo.ps1
```

종료는 Spring 터미널에서 `Ctrl+C`, DB 종료는 아래 명령이다. 볼륨을 지우지 않으므로 재실행·브라우저 새로고침 후에도 일정이 유지된다.

```powershell
docker compose --env-file .env.example -f compose.demo.yml down
```

## 구현 구조와 정책

- `demo/GeminiChatModel`: 기존 태그 추천 `GeminiClient`와 별도인 대화 클라이언트. 현재 저장소 SDK `google-genai:1.61.0` 유지. `schedule_intent` Function Declaration과 `ANY` 모드를 사용한다. 모델명 설정 가능. 2.5 Flash는 신규 사용자 접근이 제한되어 기본 모델은 공식 Function Calling 지원 목록의 3.5 Flash-Lite로 선택했다. 샘플링 매개변수나 마지막 model-role 프리필을 사용하지 않는다. HTTP 제한 30초, 자동 재시도 1회 시도(추가 자동 재시도 없음).
- `demo/ChatService`: 함수명·필드·타입·날짜·시간·범위 검증, 세션 상태, 대상 검색, 후보 선택, 확인, 실행 영수증을 관리한다. 모델 인자를 기존 생성·수정 DTO로 변환한 후 Jakarta Validation을 적용한다.
- DB 일정 변경은 **기존 `ScheduleService`의 생성·일별 조회·상세·수정·삭제 메서드만** 호출한다. 날짜·제목 검색은 소유자가 제한된 일별 조회 결과를 필터링한다. 모델에게 실행 가능한 ID를 주지 않으며, 출력의 `schedule_id` 등 허용되지 않은 필드는 거부한다. 기존 JWT 필터와 서비스 소유자 검사를 그대로 사용한다.
- `demo/DemoController`, `DemoSecurity`: `demo` 프로필에서만 등록한다. 로그인은 테스트 사용자 1/2만 발급한다. 최초 로그인 시 `unplan-local-chatbot-demo-{1,2}` 계정을 준비하고 기존 JWT로 1시간 토큰을 발급한다. 다른 사용자로 바꾸면 그 사용자의 세션·목록으로 전환한다.
- `resources/demo/chat.html`: 한국어 채팅·날짜 선택·예시 버튼·후보 선택·삭제 확인·처리 상태·오류와 동일 요청 재시도·일정 목록. 모델 결과로 목록을 가정하지 않고 매 요청 후 `/demo/schedules`로 실제 DB를 다시 조회한다. 텍스트는 `textContent`로 출력한다. JWT는 페이지 메모리에만 둔다.
- `demo/DemoReceipt*`: 실행 영수증 테이블. `(member, session UUID, request UUID)`를 키로 하며, 요청 본문 SHA-256과 결과를 저장한다. **일정 변경과 영수증은 동일 트랜잭션**으로 커밋한다. 같은 요청 재전송은 저장된 결과를 반환하고 다른 본문의 같은 ID는 거부한다. JVM 재시작으로 대화 메모리가 없어져도 영수증이 중복 실행을 막는다. 이 추가 테이블의 엔티티 매핑은 공통 JPA 스캔에 포함되지만, 영수증을 쓰는 실행 계층은 `demo`에만 등록된다.
- 기존 태그 추천은 유지한다. 키가 비어 있을 때 서버 시작 자체가 실패하지 않도록 기존 `GeminiClient`는 키 없이 호출될 때 기존 `AI_API_UNAVAILABLE` 오류를 반환하도록 조정했다.

신규 일정의 기존 필수 필드는 실제 enum인 **`DAILY_TASK`**로 고정하고 `is_remind_on=false`, 반복 설정 없음으로 만든다. `NONE`이라는 enum은 없으며 사용하지 않는다. 제목·날짜·시작·종료 또는 소요시간은 사용자에게 받아야 한다. 일정 추가 시 태그 추천 API는 별도로 호출하지 않는다. 수정 시 전달하지 않은 태그·알림·메모·장소 등은 기존 PATCH 정책대로 유지한다. 이번 대화 함수에서 태그·알림·좌표 자체의 변경은 제공하지 않는다.

## 대화 상태와 제한

매 모델 호출에 서버가 계산한 `ZonedDateTime.now(Asia/Seoul)`·시간대·최근 대화·미완성 요청·검색 후보·선택을 전달한다. “내일”, “이번 주 금요일”의 의미 해석은 Gemini가 담당한다. 자동 테스트는 이미 구조화된 날짜를 대체하므로 실제 한국어 날짜 해석 품질을 증명하지 않는다.

세션은 사용자 ID와 브라우저 `sessionStorage`의 UUID로 구분한다. 최대 200개, 1시간 미사용 시 정리, 최근 대화는 약 12개 항목으로 제한한다. 초과 시 오래된 세션을 제거한다. 서버 재시작·만료 시 정보 보완과 선택은 다시 요청해야 한다. DB 일정·실행 영수증은 유지된다. 영수증은 이 로컬 데모에서 자동 삭제하지 않는다. 한 JVM에서 요청을 직렬화하는 데모 구조이므로 다중 서버 운영용 구현은 아니다.

날짜가 없는 대상 검색은 날짜를 질문한다. 일정 후보가 여러 개면 시간 순으로 순번을 보여 주고, 추가 응답이나 선택 버튼으로 원래 작업을 잇는다. 대상이 없으면 실행하지 않는다. 새 작업은 이전 미완성 요청을 대체한다. “그 회의”는 서버가 마지막으로 선택한 실제 일정을 사용한다.

종료 시각을 추정하지 않는다. 시간 변경은 시작·종료 또는 소요시간을 함께 받는다. “한 시간 미뤄”는 서버에서 시작·종료를 함께 이동해 길이를 유지한다. “5시로”는 오전/오후 및 시작/종료를 확인한다. 자정을 넘기는 일정과 기간 일정은 지원하지 않는다.

반복 생성 요청은 거부하며, 기존 반복 일정은 표시할 수 있지만 수정·삭제는 상세의 `is_recurring` 확인 후 거부한다. 발생분이 원본과 같은 ID를 사용하는 기존 구조에서 원본을 잘못 변경하지 않도록 한다. 기간 일정도 변경·삭제하지 않는다.

삭제 요청에는 대상 제목·날짜·시각·장소와 확인 버튼을 반환한다. 확인 토큰은 서버 세션에만 보관한 대상·스냅샷·5분 만료에 연결된다. 다른 사용자·세션, 만료, 확인 후 변경된 대상은 거부한다. 확인 버튼을 누르기 전에는 삭제하지 않는다. 새로운 대화는 이전 확인을 무효화한다. 말로만 “네”라고 보내서는 삭제하지 않는다.

실기기 앱 연결은 `DEMO_BIND_ADDRESS`를 PC의 사설 IP로 지정해 같은 Wi-Fi에서 접근할 수 있다. 기본값은 `127.0.0.1`이다. 앱 실행 방법은 `unplan-app-demo/docs/chatbot-demo.md`를 참조한다.

## API 계약

| 요청 | 인증 | 동작 |
| --- | --- | --- |
| `GET /demo` | 공개, demo 전용 | 한 페이지 UI |
| `POST /demo/login?user=1` | 공개, demo 전용 | 테스트 사용자 1 또는 2의 JWT 발급 |
| `GET /demo/schedules?date=2026-11-04` | 기존 Bearer JWT | 실제 사용자 일정 목록 |
| `POST /demo/chat` | 기존 Bearer JWT | 해석·질문·실행·삭제 확인 |

일반 채팅 본문 (`snake_case`):

```json
{
  "session_id": "f7d2af54-8abd-475d-9050-d403101e639a",
  "request_id": "812d0e12-20e3-4a18-ad49-8204fdf8ade9",
  "message": "내일 오후 3시부터 4시까지 팀 회의 추가해줘"
}
```

삭제 확인은 같은 `session_id`, **새로운** `request_id`, 서버가 준 `confirmation_token`만 보낸다. 메시지와 토큰을 동시에 보내지 않는다. 네트워크 오류의 재전송은 원래 ID와 원래 본문을 유지한다. 성공/질문 응답은 HTTP 200과 `status` (`done`, `listed`, `question`, `selection`, `confirmation`), `message`로 구별한다. 서비스 검증·잘못된 인자는 HTTP 400, 모델 호출 실패는 502이며 성공 문장으로 바꾸지 않는다. 인증이 없는 요청은 기존 Security 정책으로 차단한다.

## 실행 검증

2026-11-03 로컬에서 실행한 결과:

- Java 21 / Spring Boot 4.0.6 / SDK 1.61.0 컴파일 성공.
- `./gradlew test`: **289개 통과, 실패 0**. 기존 일정·추천·인증 등의 테스트 포함. 보고서는 `build/reports/tests/full-suite/index.html`에 보존했다.
- 챗봇 관련 **25개 테스트**: 실제 HTTP·JWT·기존 일정 서비스·DB를 실행하고 모델 해석만 대체한 통합 테스트 18개, SDK와 로컬 HTTP 대체 서버 테스트 5개, 일반 프로필에서 데모 빈 비등록 1개, 외부 DB·프로필 혼합 차단 1개.
- 실제 PostgreSQL 17의 별도 `unplan_chatbot_demo_test` DB에서도 챗봇 테스트 25개 통과. 데모 본 DB의 데이터는 테스트가 삭제하지 않는다.
- 최소 검증: 생성과 DB/화면 목록 API 조회, 소요시간 정보 보완, 검색 후 수정·기존 값 유지, 동명 후보 선택, 삭제 전 유지·확인 후 삭제, 다른 사용자·세션 차단, 중복 시간 오류·수정 롤백, 재전송·동시 재전송·메모리 유실 후 중복 방지, Gemini 오류·미허용 함수/인자, 반복 원본 보호, 변경된 삭제 대상 보호, 모호한 시간 질문 후 처리.
- 데모 PostgreSQL 컨테이너 정상, Spring `127.0.0.1:18080` 기동, HTML 200·테스트 로그인 200·실제 DB 목록 조회 200·키 없는 자연어 호출의 502 안내를 HTTP로 확인했다. UI JavaScript `node --check` 통과. 실행 중인 데모 DB에 사용자 1/2를 준비하고, 기존 `/schedule` API로 2026-11-04 오전 9시~9시 30분의 “로컬 데모 샘플” 1건을 생성했다(201). 화면 목록 API를 새로 두 번 조회해 유지되는 것과 사용자 2에게는 보이지 않는 것을 확인했다. 이 샘플은 AI 생성 결과가 아니다.
- **미검증:** 실제 Google Gemini 호출, 실제 한국어 상대 날짜/문맥 해석 품질. `DEMO_GEMINI_API_KEY`가 없어 실행하지 않았다. SDK 테스트의 HTTP 응답은 로컬 대체 데이터이며 실제 AI 성공이 아니다.
- **미검증:** 실제 브라우저 클릭·스크린샷·반응형 시각 확인. 브라우저 도구가 `browser access host is unavailable`로 연결되지 않았다. HTML과 UI가 사용하는 서버 경로는 확인했지만 화면 렌더링을 검증했다고 주장하지 않는다. PowerShell 명령은 제공했으며 이 macOS 환경에서 Windows 실행은 직접 검증하지 못했다.

테스트 재현 (H2, 외부 API·키 불필요):

```powershell
.\gradlew.bat test
```

PostgreSQL 재현 (기본 DB 포트 `55439`, 테스트 DB만 `create-drop`):

```powershell
docker compose --env-file .env.example -f compose.demo.yml up -d --wait
# 최초 한 번만 생성. 이미 존재하면 이 줄을 건너뛴다.
docker compose --env-file .env.example -f compose.demo.yml exec -T db createdb -U unplan_demo unplan_chatbot_demo_test
$env:CHATBOT_TEST_POSTGRES = "true"
.\gradlew.bat test --tests 'com.unplan.unplanserver.demo.*' --rerun-tasks
Remove-Item Env:CHATBOT_TEST_POSTGRES
```

macOS/Linux은 `CHATBOT_TEST_POSTGRES=true ./gradlew test --tests 'com.unplan.unplanserver.demo.*' --rerun-tasks`로 실행한다. 이 옵션의 테스트 DB 포트는 재현성을 위해 `55439`로 고정되어 있다. 마지막 테스트 보고서는 `build/reports/tests/test/index.html`이다.

## 한국어 시연 순서

실제 Gemini 키 설정 후 위 주소에서 사용자 1을 선택한다. DB에 같은 시간의 일정이 이미 있다면 비어 있는 다른 날짜로 바꿔서 시연한다.

1. “내일 오후 3시부터 4시까지 팀 회의 추가해줘” → 생성 후 우측 날짜와 목록 반영.
2. “내일 일정 보여줘” → 실제 DB 목록.
3. “내일 팀 회의 한 시간 미뤄줘” → 오후 4~5시로 변경.
4. “그 회의 장소를 홍대입구로 바꿔줘” → 시간 유지, 장소만 변경.
5. “내일 오후 6시에 운동 추가해줘” → 소요시간 질문. “한 시간” → 오후 6~7시 생성.
6. “내일 오전 10시부터 11시까지 팀 회의 추가해줘” → 동명 일정 하나 더 생성.
7. “내일 팀 회의 장소를 강남역으로 바꿔줘” → 후보 선택 질문. “두 번째 거” → 시간 순 두 번째만 변경.
8. “내일 팀 회의 삭제해줘” → 후보 선택 → 대상 확인. 확인 전 새로고침하면 일정 유지. **이 일정 삭제 확인** 버튼 → 삭제 후 목록 반영.
9. 사용자 2로 전환 → 사용자 1의 일정이 보이지 않음. 사용자 1로 돌아오고 브라우저 새로고침 → 저장한 일정 유지.
10. “매주 월요일 팀 회의 추가해줘” → 이번 버전의 반복 제한 안내.

지원 범위 확인 자료: [Google Function Calling 공식 문서](https://ai.google.dev/gemini-api/docs/function-calling), [Gemini 3.5 Flash-Lite 지원 범위](https://ai.google.dev/gemini-api/docs/models/gemini-3.5-flash-lite), [모델 지원 일정](https://ai.google.dev/gemini-api/docs/deprecations), [Google Java SDK](https://github.com/googleapis/java-genai). 문서의 최신 예시와 저장소 SDK 버전이 다를 수 있어 설치된 1.61.0의 API를 직접 컴파일하고 HTTP 대체 응답으로 확인했다.


## 챗봇 추천 연결 (2026-11-04)

- `RECOMMEND`: “내일 학교 공부 1시간 언제 하면 좋아?”는 신규 일정 저장 없이 기존 큐 카드 시간 추천과 공통인 빈 시간 탐색 경로를 사용한다. 기존·반복 일정, 15분 버퍼, 저장된 수면 패턴과 추천 제외 시간대·최소 여유 시간, 사용자가 명시한 시간 범위를 반영한다. 최대 3개 후보를 시간순으로 제시한다. 집중도가 가장 높은 시간이라는 의미는 아니다. 수면/설정이 없으면 해당 제약은 적용되지 않는다.
- 제목 없이 “내일 할 일 추천해줘”는 기존 `RecommendationService.getConditionRecommendations`의 컨디션·큐 카드·회복 수단 추천을 사용한다. 측정 기록이 없으면 해당 서비스의 기존 기본값을 사용한다.
- `ACCEPT_RECOMMENDATION`: 현재 사용자·대화의 서버 추천 순번만 수락한다. 5분 만료, 최신 일정/설정 재검사 후 새 할 일은 기존 `ScheduleService`로 생성하고, 큐 카드/회복 수단은 기존 추천 수락 서비스로 처리한다. 영수증으로 재전송 시 중복 반영을 방지한다. 자정 종료 후보는 이번 단일 날짜 챗봇에서 제외한다.
- 앱은 `recommended` 응답과 이유를 표시하고 **이 시간에 일정 반영** 버튼을 제공한다. 소요시간이 없으면 질문하고, 빈 시간이 없으면 조건 변경을 안내한다. 기존 조회로 대체하지 않는다.
- 수면 목표 미등록을 기본값으로 처리하는 기존 경로에서 내부 읽기 예외가 외부 추천 트랜잭션을 rollback-only로 만들던 문제도 수정했다.
