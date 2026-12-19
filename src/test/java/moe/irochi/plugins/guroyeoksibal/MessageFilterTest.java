package moe.irochi.plugins.guroyeoksibal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class MessageFilterTest {

    private static MessageFilter.Patterns patterns;

    @BeforeAll
    static void loadDefaultWords() throws IOException {
        patterns = FilterGoldenTest.compile(FilterGoldenTest.defaultCsvLines());
    }

    @Test
    void exceptionWordsOnlyCoverTheSwearInsideThem() {
        MessageFilter.Patterns p = FilterGoldenTest.compile(List.of("시발,꺼져", "!시발점"));
        assertNull(MessageFilter.filter("시발점에서 출발", p, false, '*'));
        // 예외 단어 밖의 욕설과, 풀어 쓴 예외 단어는 그대로 막음
        assertNotNull(MessageFilter.filter("시발점아 꺼져", p, false, '*'));
        assertNotNull(MessageFilter.filter("시발", p, false, '*'));
        assertNotNull(MessageFilter.filter("시.발.점", p, false, '*'));
        assertEquals("시발점 **", MessageFilter.filter("시발점 꺼져", p, true, '*').replacement());
    }

    @Test
    void ordinarySentencesPass() {
        for (String message : List.of(
            "다시 발로 차",
            "10시 발 열차",
            "야 설마",
            "야 동네 가자",
            "야 동네 사람들",
            "야 동아리 가자",
            "스폰 존 나가자",
            "김 씨 발이 아프대",
            "몇 개 년도",
            "우리집 개 소리가 커",
            "지금 몇 시 발이야",
            "니 엄마가 전화했어",
            "임시NPC발견",
            "다시VIP발급",
            "다시IP발급",
            "10시KTX발 열차",
            "응https://discord.gg/abc디코",
            "물걸레에",
            "대걸레에서",
            "마이애미의",
            "미니미이다",
            "배운지이틀",
            "욕조같아",
            "전화 걸래",
            "내기 걸래?",
            "어 마이 갓",
            "엄마위해",
            "엄마의 요리",
            "디져트",
            "쉬바나",
            "시발점에서 출발",
            "욕이나 패드립보다",
            "병먹금",
            "삼시세끼",
            "아이템 주운지",
            "고마운지 모르겠다",
            "ㅇㅈ ㄴㄴ",
            "ㅇㅈ ㄹㅇ",
            "빨간색스킨",
            "회색스톤",
            "프로펠라",
            "더빙시간",
            "고화질압축",
            "어디져?",
            "들어오는중ㅇ?",
            "방구석 ㅍ피클",
            "아카펠라",
            "장애인석",
            "시각장애인",
            "자폐아동",
            "멸치 대가리",
            "하니엄마",
            "아니엄마가 불러서",
            "서버 꺼져서 못 들어감",
            "상자 뒤져야지",
            "찾아가리라",
            "마음에 새기야지"
        )) {
            assertNull(MessageFilter.filter(message, patterns, false, '*'), message);
        }
    }

    @Test
    void bypassSpellingsAreCaught() {
        for (String message : List.of(
            "병a신",
            "씌발",
            "미췬",
            "병쉰",
            "쌔끼야",
            "장애인섀끼야",
            "친구없는새기야",
            "뭔 개븅이",
            "육변기 븅딱아",
            "니 어마이 대가리",
            "꺼져가라",
            "꺼져가세요",
            "너는 뒤져야 돼",
            "빨리 꺼져서 다신 오지마",
            "내꺼 빨아야지",
            "시ㅋ발",
            "병ㅋ신",
            "ㅈ ㄴ 웃기네",
            "ㅅ ㅂㅋㅋ",
            "ㅋㅋㅅ ㅂ",
            "ㅈ ㄴㅋㅋ",
            "ㅆ ㅂㅎ",
            "ㅠㅠㅂ ㅅ",
            "tlqkf",
            "시bal",
            "디져라",
            "응 니네 엄마 우유만들기 장인",
            "책상아래서 펠라중인데",
            "시발점아 꺼져"
        )) {
            assertNotNull(MessageFilter.filter(message, patterns, false, '*'), message);
        }
    }

    @Test
    void replaceMasksOnlyTheSwearAroundExceptionWords() {
        assertEquals("물걸레에 **", MessageFilter.filter("물걸레에 시발", patterns, true, '*').replacement());
        assertEquals("****", MessageFilter.filter("븅븅신신", patterns, true, '*').replacement());
    }

    @Test
    void exceptionPrefixToleratesASpaceAndPlainWordsAreNotExceptions() {
        assertEquals(MessageFilter.allowPattern("!시발점"), MessageFilter.allowPattern("! 시발점"));
        assertNull(MessageFilter.allowPattern("시발점"));
    }

    @Test
    void leetNextToItsOwnLetterIsCaught() {
        // pusssy, booobs and shiity are blocked; their leet spellings must be too
        for (String message : List.of("pus$$y", "a$$s", "b0o0bs", "sh1ity", "fucko0f")) {
            assertNotNull(MessageFilter.filter(message, patterns, false, '*'), message);
        }
    }

    @Test
    void replaceKeepsTheRestOfTheMessageWhenLowercasingDependsOnContext() {
        // "Σ" lowercases to "ς" at the end of a word but to "σ" on its own
        assertEquals("**** ΟΔΟΣ", MessageFilter.filter("FUCK ΟΔΟΣ", patterns, true, '*').replacement());
    }

    @Test
    void csvWordsTrimSpacesThatNormalizationProduces() {
        // NBSP and ideographic space become ' ' only after NFKC, so trimming first left them in the word
        assertEquals(List.of("testword", "테스트"), MessageFilter.csvWords("testword\u00A0,\u3000테스트"));
        assertEquals(List.of(), MessageFilter.csvWords("\uFEFF# comment"));
        assertEquals(List.of(), MessageFilter.csvWords("\u3000# comment"));
        assertEquals(List.of(), MessageFilter.csvWords("\u00A0# comment"));
        assertEquals(List.of(), MessageFilter.csvWords("  "));
    }

    @Test
    void replaceLeavesNothingTheFilterWouldCatchAgain() throws IOException {
        // masking the middle "시발" of "시시발발" used to leave "시**발", which the filter itself catches
        assertEquals("****", MessageFilter.filter("시시발발", patterns, true, '*').replacement());
        assertEquals("*****", MessageFilter.filter("fuㅗck", patterns, true, '*').replacement());

        for (String line : java.nio.file.Files.readAllLines(
            java.nio.file.Path.of("src/test/resources/filter-golden.tsv")
        )) {
            String input = line.substring(0, line.indexOf('\t'));
            MessageFilter.Result first = MessageFilter.filter(input, patterns, true, '*');
            if (first == null || first.replacement() == null) continue;
            MessageFilter.Result again = MessageFilter.filter(first.replacement(), patterns, true, '*');
            assertEquals(null, again, input + " -> " + first.replacement());
        }
    }

    @Test
    void replaceStopsWhenTheReplaceCharIsItselfAWord() {
        // masking changes nothing once normalized ('ㅗ' over "ㅗ", 'X' over "xx"), so the message is blocked
        assertEquals(null, MessageFilter.filter("ㅗ", patterns, true, 'ㅗ').replacement());
        MessageFilter.Patterns xx = FilterGoldenTest.compile(List.of("xx"));
        assertEquals(null, MessageFilter.filter("XX", xx, true, 'X').replacement());
        assertEquals(null, MessageFilter.filter("ＸＸ", xx, true, 'X').replacement());
        assertEquals("ㅗㅗㅗㅗ", MessageFilter.filter("fuck", patterns, true, 'ㅗ').replacement());
        assertEquals("좆좆좆좆", MessageFilter.filter("fuck", patterns, true, '좆').replacement());
    }

    @Test
    void allCapsCountsAsciiCapitalsAndRejectsAnyOtherLetter() {
        assertEquals(true, MessageFilter.isAllCaps("HELLO WORLD!!", 6));
        assertEquals(true, MessageFilter.isAllCaps("§cHELLO§lWORLD 123", 6));
        assertEquals(false, MessageFilter.isAllCaps("HELLO", 6));
        assertEquals(false, MessageFilter.isAllCaps("HELLO WORLd", 6));
        assertEquals(false, MessageFilter.isAllCaps("HELLO WORLD 안녕", 6));
        // full-width and math capitals count as their ASCII letters, as in the profanity filter
        assertEquals(true, MessageFilter.isAllCaps("ＨＥＬＬＯ ＷＯＲＬＤ", 6));
        assertEquals(
            true,
            MessageFilter.isAllCaps("\uD835\uDC07\uD835\uDC04\uD835\uDC0B\uD835\uDC0B\uD835\uDC0E!!", 5)
        );
        assertEquals(false, MessageFilter.isAllCaps("ＨＥＬＬＯ ｗｏｒｌｄ", 6));
        assertEquals(true, MessageFilter.isAllCaps("§§HELLOWORLD", 6));
        // letters outside the BMP (CJK Ext-B 𠀀, Deseret small 𐐨) are other letters too
        assertEquals(false, MessageFilter.isAllCaps("HELLO WORLD \uD840\uDC00", 6));
        assertEquals(false, MessageFilter.isAllCaps("HELLO WORLD \uD801\uDC28", 6));
    }
}
