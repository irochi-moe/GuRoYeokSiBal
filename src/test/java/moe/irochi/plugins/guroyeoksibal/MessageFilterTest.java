package moe.irochi.plugins.guroyeoksibal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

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
