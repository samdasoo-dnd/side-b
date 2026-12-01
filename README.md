# Side B 📼

광고 없는 유튜브 카세트 플레이어 — 스포티파이처럼 탐색하고, 카세트 데크에 테이프를 꽂아 재생하는 안드로이드 앱입니다.
네이티브 Kotlin + Jetpack Compose + Media3, 유료 서버 없이 기기 안에서만 동작합니다.

## 기능

- **카세트 데크 재생 화면** — 데크 슬롯에 꽂힌 카세트 라벨에 현재 곡의 앨범 아트가 들어가고, 재생 중에는 두 릴이 회전합니다.
  곡이 바뀌면 기존 테이프가 빠지고 새 테이프가 데크에 **찰칵** 꽂히는 애니메이션과 진동 피드백이 있습니다.
- **추천 모드 배지** — 상단에 `✨ AI DJ` / `📊 통계 추천` 배지와 Gemini 분당·일일 사용 게이지를 표시합니다.
  Gemini 무료 키 한도(429)·오류·키 없음이면 자동으로 **온디바이스 통계 추천**으로 전환됩니다.
- **탐색 홈** — ① 최근 들은 음악 기반 추천 ② 비슷한 아티스트 찾기 ③ 음악 파고들기(무드/장르)
  ④ 이번 주 취향 신곡 ⑤ 이번 주 신곡(애플 뮤직 공개 피드).
- **검색(YouTube Music)** — 유튜브 뮤직 **곡(songs)** 검색으로 가수 이름·단일 곡만 보여 주고 바로 재생·큐 추가.
  플레이리스트·메들리·모음집(12분 초과·`1시간`, `플레이리스트`, `모음`, `메들리`, `Full Album` 등)은 결과에서 제외합니다.
- **보관함** — 좋아요, 내 플레이리스트(생성·이름변경·삭제·곡 담기), 최근 재생. 모두 Room DB 에 영구 저장.
- **안드로이드 오토** — 차량 화면에서 `홈(추천) · 좋아요 · 내 플레이리스트 · 최근 재생` 탐색 트리와 검색을 쓰고,
  핸들·차량 버튼으로 재생/일시정지/다음/이전이 동작합니다.
- **오프라인 캐시** — 들은 곡 오디오를 기기에 최대 256MB 캐시(설정에서 끄기 가능).

## 기술 구성 (100% 무료 · 온디바이스)

| 영역 | 사용 |
| --- | --- |
| 음원 | **NewPipeExtractor**(서명·n-param 해독 내장)로 유튜브 **오디오 스트림만** 추출 → Media3 ExoPlayer 재생 (광고·웹 플레이어 없음) |
| 스트림 폴백 | `NewPipeExtractor` → InnerTube `ANDROID_VR` → `IOS` → `ANDROID` 사슬. 실패하면 사유를 재생 화면에 그대로 표시하고 “다시 시도” 제공 |
| 재생 진단 | 설정 → **재생 진단**: 검색 → 추출(NewPipe·InnerTube) → 스트림 주소 접속(HTTP 코드)까지 한 번에 확인 |
| 안드로이드 오토 | `MediaLibraryService` + `MediaLibrarySession` + `res/xml/automotive_app_desc.xml` |
| 추천 AI | Gemini `gemini-3.5-flash-lite` → `gemini-flash-lite-latest` → `gemini-3.5-flash` 폴백 사슬 |
| 통계 추천 | 기기 안 재생 기록·좋아요의 아티스트 빈도 기반 (키 없이도 동작) |
| 신곡 피드 | Apple Music 공개 RSS(`rss.marketingtools.apple.com`) + iTunes RSS 폴백 |
| 저장 | Room DB (곡·좋아요·플레이리스트·기록), SharedPreferences (설정·Gemini 사용량) |
| UI | Jetpack Compose, Neo둥근모 / Press Start 2P 픽셀 폰트 |

## 빌드

```bash
./gradlew :app:assembleRelease
```

GitHub Actions(`.github/workflows/build-apk.yml`)가 같은 빌드를 돌리고 `SideB-v1.0.3.apk` 를
Artifact 와 Release 에 올립니다.

### 서명 키

업데이트를 덮어쓰기 설치하려면 항상 같은 키로 서명해야 합니다.
저장소 Secret 에 아래 값을 넣으면 워크플로우가 그 키로 서명합니다.

- `ANDROID_KEYSTORE_BASE64` — `sideb-release.jks` 를 base64 로 인코딩한 값
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS` (`sideb`)
- `ANDROID_KEY_PASSWORD`

## 사용

1. APK 설치 후 앱 실행 → 재생 화면(데크).
2. `검색` 에서 곡을 찾아 재생하거나, `HOME` 에서 추천 테이프를 재생.
3. 설정(톱니) → Gemini API 키 입력(`AQ.…` 또는 `AIza…`) → **키 테스트** 로 확인.
4. 차량에서는 USB 연결 후 안드로이드 오토 런처의 미디어 앱 목록에서 **Side B** 선택.

## 검증한 것 / 검증하지 못한 것

빌드·서명·매니페스트는 GitHub Actions 로그와 `aapt2`/`apksigner` 로 확인했습니다.

- `assembleRelease` 성공, 고정 키(CN=Side B)로 v2 서명, `com.donsik.sideb.player.PlaybackService`(exported,
  `foregroundServiceType=mediaPlayback`)와 `com.google.android.gms.car.application` 메타데이터 포함.
- 유튜브 뮤직 **곡 검색** 실제 동작 확인(2026-12-01) — `WEB_REMIX` 는 한국어 곡명·가수명(`아이유(IU)`), NewPipe `music_songs` 는 약 0.5~1초에 8~20곡. 아티스트 정제·합본 제외는 `YouTubeMusicSearchTest.kt`
- 유튜브 **일반 검색**(InnerTube WEB) 확인 → `tools/verify_youtube.py`
- Room 저장소(좋아요·플레이리스트·최근 재생·캐시) → `app/src/test/java/.../MusicRepositoryTest.kt`
- 화면 렌더링(재생·홈) → `ScreenshotTest.kt` 가 `app/build/screenshots/` 에 PNG 로 저장
- 애플 뮤직 공개 피드: 2026-11 기준 `new-releases` 경로는 404, `most-played/{n}/songs.json` 만 열립니다.
  그래서 “이번 주 신곡” 섹션은 신곡 피드 → 인기곡 피드 순으로 자동 폴백합니다.
- 재생 실패 안내 → `YouTubeResolveTest.kt` (추출기 1순위 사용, 캐시 재사용, 봇 확인·비공개 사유 한국어 변환,
  NewPipeExtractor 가 Android/Robolectric 환경에서 실제로 로드되는지) + `ScreenshotTest` 의 `player-error` 화면
- **음원 스트림 추출 자체는 이 개발 환경(AWS 데이터센터 IP)에서 유튜브가 막아 직접 확인하지 못했습니다.**
  (검색은 정상, `player` 는 `LOGIN_REQUIRED` — NewPipeExtractor 로도 동일) 폰의 통신사/가정 네트워크에서는 통과하는 경우가 많습니다.
  그래서 폰에서 바로 원인을 볼 수 있도록 ① 실패 사유를 재생 화면 패널·토스트로 표시 ② 설정의 **재생 진단** ③ 봇 확인·네트워크처럼
  모든 곡에 걸리는 사유면 다음 곡으로 넘기지 않고 그 자리에서 멈추도록 했습니다.

## 라이선스 / 크레딧

- 폰트: Neo둥근모(OFL 1.1), Press Start 2P(OFL 1.1) — `licenses/FONTS.txt`
- 라이브러리: AndroidX Media3, OkHttp, Room, Coil, Kotlin Coroutines, **NewPipeExtractor v0.27.1 (GPLv3)**
  — NewPipeExtractor 는 GPLv3 라이선스입니다. 이 저장소는 소스 전체를 공개하므로 라이선스 조건을 만족합니다.

개인용으로 만든 앱입니다. 유튜브 약관·저작권은 사용자 책임 하에 확인하세요.
