package com.donsik.sideb.net

/**
 * 검색 결과를 '한 곡' 단위로 다듬는 규칙 모음 (v1.0.3).
 *
 * v1.0.2 까지는 일반 유튜브 동영상 검색을 그대로 써서
 *  · 아티스트 칸에 유튜버(채널) 이름이 들어가고
 *  · 30분~1시간짜리 플레이리스트·모음 영상이 곡처럼 섞여 들어왔습니다.
 *
 * 이 파일은 그 두 가지를 문자열 규칙만으로 고칩니다.
 *  · [cleanArtist]  — "아이유 - Topic", "IUVEVO" 같은 채널식 이름을 가수 이름으로
 *  · [cleanTitle]   — "밤편지 (Official Video)" 같은 태그 제거
 *  · [splitArtistFromTitle] — "IU - 밤편지" 처럼 제목에 가수가 적힌 제목 분리
 *  · [accept]       — 길이(12분 초과)·제목 키워드로 합본(플레이리스트·모음·메들리) 제외
 *  · [isLegacyGeneralVideo] — v1.0.4 이전 기록에 남은 일반 유튜브(유튜버) 영상 판정
 *
 * 안드로이드 의존이 없어 JVM 단위 테스트로 그대로 검증합니다.
 */
object TrackFilters {

    /** 한 곡으로 볼 수 있는 최대 길이 — 이보다 길면 모음·메들리로 봅니다. */
    const val MAX_SINGLE_MS = 12 * 60_000L

    private val WS = Regex("\\s+")
    private val IGNORE = RegexOption.IGNORE_CASE

    private val TOPIC_SUFFIX = Regex("\\s*[-–—]\\s*(?:topic|주제)\\s*$", IGNORE)
    private val VEVO_SUFFIX = Regex("vevo\\s*$", IGNORE)
    private val TRAILING_MARKS = Regex("[\\s\\-–—|·,]+$")
    private val LEADING_MARKS = Regex("^[\\s\\-–—|·,]+")

    /** 제목 안의 "(Official Video)", "[MV]", "(가사)" 같은 괄호 태그. */
    private val BRACKET_TAG = Regex(
        "[\\[\\(（]\\s*(?:" +
            "official\\s*(?:music\\s*)?(?:video|audio)|official\\s*m/?v|m/?v|mv|music\\s*video|" +
            "뮤직\\s*비디오|뮤직비디오|lyric\\s*video|가사|lyrics?|audio|visuali[sz]er|4k|8k|hd|hq" +
            ")\\s*[\\]\\)）]",
        IGNORE
    )

    /** 괄호 없이 붙는 "Official MV", "Music Video", "Official Audio" 같은 문구. */
    private val BARE_TAG = Regex(
        "(?<![\\p{L}\\p{N}])(?:" +
            "official\\s*(?:music\\s*)?video|official\\s*audio|official\\s*m/?v|" +
            "music\\s*video|lyric\\s*video)(?![\\p{L}\\p{N}])",
        IGNORE
    )

    private val EMPTY_BRACKETS = Regex("[\\[\\(（]\\s*[\\]\\)）]")

    /** 제목 맨 앞에 붙은 대괄호 태그("[굿 윌 헌팅] ", "[가사] "). */
    private val LEADING_TAG = Regex("^\\s*[\\[\\(（][^\\]\\)）]{1,40}[\\]\\)）]\\s*")

    /** 일반 유튜브(유튜버) 영상 제목에만 붙는 표시 — v1.0.4 기록 정리 판정용. */
    private val LEGACY_TITLE_MARKS = listOf(
        "[가사", "(가사", "가사 해석", "가사해석", "한글 가사", "가사/", "가사,", "[lyrics", "(lyrics",
        "[mv", "(mv", "[m/v", "(m/v", "official video", "official mv", "official music video",
        "official audio", "music video", "뮤직비디오", "뮤직 비디오", "1시간", "full album"
    )

    /** "IU - 밤편지" 처럼 제목 앞에 가수가 적힌 형태. */
    private val HYPHEN_SPLIT = Regex("^(.{1,40}?)\\s[-–—]\\s(.+)$")

    /** 합본이 확실한 제목 패턴 — 곡 제목으로 쓰이기 어려운 것만 넣습니다. */
    private val COMPILATION_PATTERNS = listOf(
        Regex("플레이\\s*-?\\s*리스트", IGNORE),
        Regex("play\\s*-?\\s*list", IGNORE),
        Regex("(?:^|\\s)플리(?:\\s|$)"),
        Regex("모음(?:집)?"),
        Regex("모아\\s*(?:듣기|보기)"),
        Regex("메들리|메들레이|medley", IGNORE),
        Regex("(?:연속|이어|계속)\\s*(?:듣기|재생)"),
        Regex("무한\\s*반복|반복\\s*재생"),
        Regex("전곡"),
        Regex("full\\s*(?:album|ep|ost)", IGNORE),
        Regex("(?:^|[^0-9])(?:[1-9]|10)\\s*시간"),
        Regex("\\b(?:[1-9]|1[0-9]|2[0-4])\\s*(?:hours?|hrs?|h)\\b", IGNORE),
        Regex("\\b(?:one|two|three|four|five|six|seven|eight|nine|ten)\\s+hours?\\b", IGNORE),
        Regex("\\bbgm\\b", IGNORE),
        Regex("노동요"),
        Regex("컴필레이션|compilation", IGNORE),
        Regex("논스톱|non[\\s-]?stop", IGNORE),
        Regex("\\btop\\s*\\d{1,3}\\b", IGNORE),
        Regex("(?:명곡|히트곡|인기곡|베스트|best|greatest\\s*hits|all[\\s-]*time\\s*best).{0,14}(?:모음|앨범|선곡)", IGNORE),
        Regex("\\b\\d{2,4}\\s*(?:곡|tracks?)\\b", IGNORE)
    )

    /** "mix" 는 리믹스(remix)·DJ 믹스와 구분해야 해서 시간·플레이리스트 맥락이 있을 때만 합본으로 봅니다. */
    private val MIX_WORD = Regex("\\bmix(?:es)?\\b", IGNORE)
    private val MIX_CONTEXT = Regex(
        "hours?|hrs?|시간|playlist|플레이\\s*리스트|플리|non[\\s-]?stop|논스톱|" +
            "continuous|seamless|loop|반복|모음|study|sleep|chill|relax|focus|공부|수면|휴식|드라이브",
        IGNORE
    )

    /** 채널식 이름에서 가수 이름만 남깁니다. */
    fun cleanArtist(raw: String): String {
        var s = raw.replace(WS, " ").trim()
        if (s.isEmpty()) return ""
        s = s.replace(TOPIC_SUFFIX, "")
        // "IUVEVO" → "IU" (채널명에 붙는 VEVO 접미사). "VEVO" 만 있으면 그대로 둡니다.
        val withoutVevo = s.replace(VEVO_SUFFIX, "").trim()
        if (withoutVevo.length >= 2) s = withoutVevo
        s = s.replace(TRAILING_MARKS, "").replace(LEADING_MARKS, "").trim()
        return when {
            s.equals("youtube", true) || s.equals("youtube music", true) -> ""
            s.equals("various artists", true) -> ""
            else -> s
        }
    }

    /** 제목에서 뮤직비디오·가사 태그를 걷어 냅니다. */
    fun cleanTitle(raw: String): String {
        var s = raw.replace(WS, " ").trim()
        if (s.isEmpty()) return ""
        s = s.replace(BRACKET_TAG, " ")
        s = s.replace(BARE_TAG, " ")
        s = s.replace(EMPTY_BRACKETS, " ")
        s = s.replace(WS, " ")
        s = s.replace(TRAILING_MARKS, "").replace(LEADING_MARKS, "").trim()
        return s
    }

    /**
     * "IU - 밤편지 (Official Video)" → ("IU", "밤편지").
     * 제목 한가운데 하이픈이 있는 곡("0X1=LOVESONG (I Know I Love You)")처럼
     * 앞부분이 짧지 않거나 괄호로 시작하면 나누지 않고 null 을 돌려줍니다.
     */
    fun splitArtistFromTitle(rawTitle: String): Pair<String, String>? {
        val title = cleanTitle(rawTitle)
        val match = HYPHEN_SPLIT.find(title) ?: return null
        val left = match.groupValues[1].trim()
        val right = match.groupValues[2].trim()
        if (right.length < 2) return null
        if (left.startsWith("(") || left.startsWith("[")) return null
        if (left.any { it == '(' || it == '[' }) return null
        if (left.count { it.isDigit() } > left.length / 2) return null
        // "1 - 2" 같은 제목 방지: 글자가 하나도 없으면 나누지 않습니다.
        if (left.none { it.isLetter() }) return null
        return cleanArtist(left) to cleanTitle(right)
    }

    /** 여러 곡이 모인 플레이리스트·메들리·모음집 제목인지. */
    fun isCompilationTitle(title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty()) return false
        if (COMPILATION_PATTERNS.any { it.containsMatchIn(t) }) return true
        return MIX_WORD.containsMatchIn(t) && MIX_CONTEXT.containsMatchIn(t)
    }

    /**
     * v1.0.4 이전 기록에 남은 **일반 유튜브(유튜버 채널) 영상**의 흔적인지.
     *
     * v1.0.4 첫 실행에서 이 판정에 걸린 기록만 유튜브 뮤직 정식 곡으로 다시 맞춥니다.
     *  · 썸네일이 일반 유튜브 플레이어 썸네일(i.ytimg.com / img.youtube.com)이면 16:9 영상
     *    (유튜브 뮤직 앨범아트는 yt3/lh3.googleusercontent.com 의 정사각형입니다)
     *  · 가사·뮤직비디오·모음 표시가 붙은 제목
     *  · 가수 칸이 비었거나 'YouTube' 인 기록
     */
    fun isLegacyGeneralVideo(title: String, artist: String, thumbnailUrl: String): Boolean {
        val thumb = thumbnailUrl.lowercase()
        if (thumb.contains("i.ytimg.com") || thumb.contains("img.youtube.com")) return true
        val t = title.lowercase()
        if (LEGACY_TITLE_MARKS.any { t.contains(it) }) return true
        if (isCompilationTitle(title)) return true
        val a = artist.trim()
        return a.isEmpty() || a.equals("youtube", true)
    }

    /**
     * 유튜버 영상 제목 앞에 붙은 대괄호 태그를 걷어 냅니다.
     * "[굿 윌 헌팅] Oasis - Live Forever" → "Oasis - Live Forever"
     */
    fun stripLeadingTags(title: String): String {
        var s = title.trim()
        while (true) {
            val m = LEADING_TAG.find(s) ?: break
            s = s.removeRange(m.range).trim()
        }
        return s
    }

    /**
     * 이 결과를 '한 곡'으로 받아들일지 판단합니다.
     *
     * @param fromMusic YouTube Music 곡(songs) 검색 결과인지.
     *   곡 검색은 단일 트랙이 보장되므로 길이만 믿고,
     *   일반 동영상 검색은 길이를 모르면 제외하고 제목 키워드까지 확인합니다.
     */
    fun accept(title: String, durationMs: Long, fromMusic: Boolean): Boolean {
        if (durationMs > MAX_SINGLE_MS) return false
        if (durationMs <= 0L) {
            // 길이를 알 수 없는 결과 — 곡 검색에서는 제목으로만 판단하고, 일반 검색에서는 버립니다.
            return fromMusic && !isCompilationTitle(title)
        }
        return if (fromMusic) true else !isCompilationTitle(title)
    }
}
