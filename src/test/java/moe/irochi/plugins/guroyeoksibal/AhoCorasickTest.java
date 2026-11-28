package moe.irochi.plugins.guroyeoksibal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AhoCorasickTest {

    private static List<String> spans(AhoCorasick ac, String text) {
        return ac
            .findMatches(text)
            .stream()
            .map(m -> m[0] + "-" + m[1])
            .toList();
    }

    @Test
    void classicOverlappingPatternsSortedByStart() {
        AhoCorasick ac = AhoCorasick.build(List.of("he", "she", "his", "hers"));
        // ushers: she(1-4), he(2-4), hers(2-6)
        assertEquals(List.of("1-4", "2-4", "2-6"), spans(ac, "ushers"));
        assertEquals(List.of("0-3"), spans(ac, "his"));
        assertEquals(List.of(), spans(ac, "xyz"));
    }

    @Test
    void sameStartKeepsShorterFirstAndSuffixChainsAllReported() {
        AhoCorasick ac = AhoCorasick.build(List.of("ab", "abc", "bc", "c"));
        assertEquals(List.of("0-2", "0-3", "1-3", "2-3"), spans(ac, "abc"));
    }

    @Test
    void repeatedCharactersAndFailureToSelf() {
        AhoCorasick ac = AhoCorasick.build(List.of("aa", "aaa"));
        assertEquals(List.of("0-2", "0-3", "1-3", "1-4", "2-4"), spans(ac, "aaaa"));
    }

    @Test
    void emptyPatternsAndEmptyText() {
        assertEquals(List.of(), spans(AhoCorasick.build(Set.of()), "anything"));
        assertEquals(List.of(), spans(AhoCorasick.build(List.of("", "a")), ""));
        assertEquals(List.of("0-1"), spans(AhoCorasick.build(List.of("", "a")), "a"));
    }

    @Test
    void nonBmpAndHangulJamo() {
        AhoCorasick ac = AhoCorasick.build(List.of("시", "😀"));
        assertEquals(List.of("0-2", "3-5"), spans(ac, "시x😀"));
    }
}
