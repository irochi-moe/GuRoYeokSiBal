package moe.irochi.plugins.guroyeoksibal;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

// Pins what the filter blocks and replaces for every default.csv word and its bypass variants.
// To regenerate after an intended change: delete the golden file and run the tests twice.
class FilterGoldenTest {

    private static final Path GOLDEN = Path.of("src/test/resources/filter-golden.tsv");
    private static final String CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    private static final String JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ";
    private static final String JONG = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";

    static List<String> defaultCsvLines() throws IOException {
        try (
            BufferedReader reader = new BufferedReader(
                new InputStreamReader(
                    FilterGoldenTest.class.getResourceAsStream("/default.csv"),
                    StandardCharsets.UTF_8
                )
            )
        ) {
            return reader.lines().toList();
        }
    }

    static List<String> words(List<String> lines) {
        List<String> words = new ArrayList<>();
        for (String line : lines) {
            line = line.replace("\uFEFF", "").trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            for (String token : line.split(",")) {
                String word = token.trim();
                if (!word.isEmpty() && MessageFilter.allowPattern(word) == null) words.add(word);
            }
        }
        return words;
    }

    // Same pattern set the plugin builds in loadBannedWords
    static MessageFilter.Patterns compile(List<String> lines) {
        Set<String> patterns = new HashSet<>();
        Set<String> deduped = new HashSet<>();
        Set<String> allow = new HashSet<>();
        for (String line : lines) {
            for (String word : MessageFilter.csvWords(line)) {
                String allowPattern = MessageFilter.allowPattern(word);
                if (allowPattern != null) {
                    allow.add(allowPattern);
                    continue;
                }
                patterns.addAll(MessageFilter.patternVariants(word));
                deduped.addAll(MessageFilter.dedupedVariants(word));
            }
        }
        deduped.removeAll(patterns);
        patterns.addAll(deduped);
        return new MessageFilter.Patterns(AhoCorasick.build(patterns), Set.copyOf(deduped), AhoCorasick.build(allow));
    }

    static String describe(MessageFilter.Result r) {
        if (r == null) return "PASS";
        return r.replacement() == null
            ? "BLOCK[" + r.matchedPattern() + "]"
            : "REPLACE[" + r.matchedPattern() + "] " + r.replacement();
    }

    private static List<String> codePoints(String s) {
        return s.codePoints().mapToObj(Character::toString).toList();
    }

    private static boolean isSyllable(int c) {
        return c >= 0xAC00 && c <= 0xD7A3;
    }

    private static String syllable(int cho, int jung, int jong) {
        return String.valueOf((char) (0xAC00 + cho * 588 + jung * 28 + jong));
    }

    private static String mapChars(String s, java.util.function.IntFunction<String> f) {
        return s.codePoints().mapToObj(f).collect(Collectors.joining());
    }

    private static String jamo(String s) {
        return mapChars(s, c -> {
            if (!isSyllable(c)) return Character.toString(c);
            int v = c - 0xAC00;
            String jong = JONG.substring(v % 28, (v % 28) + 1).trim();
            return "" + CHO.charAt(v / 588) + JUNG.charAt((v % 588) / 28) + jong;
        });
    }

    private static String stretch(String s) {
        return mapChars(s, c -> {
            if (isSyllable(c)) {
                int v = c - 0xAC00;
                int jung = (v % 588) / 28;
                return syllable(v / 588, jung, 0) + syllable(11, jung, 0) + syllable(11, jung, v % 28);
            }
            return "aeiou".indexOf(c) >= 0 ? Character.toString(c).repeat(3) : Character.toString(c);
        });
    }

    private static String leet(String s) {
        String latin = s.replace('a', '4').replace('e', '3').replace('i', '1').replace('o', '0');
        latin = latin.replace('s', '5').replace('t', '7');
        return jamo(latin).replace('ㅅ', '^').replace('ㅣ', 'l').replace('ㅇ', '0');
    }

    private static String fullwidth(String s) {
        return mapChars(s, c -> c > ' ' && c < 0x7F ? Character.toString(c + 0xFEE0) : Character.toString(c));
    }

    static List<String> variants(String w) {
        List<String> cps = codePoints(w);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        out.add(w);
        out.add(String.join(" ", cps));
        out.add(String.join(".", cps));
        out.add(
            cps
                .stream()
                .map(c -> c + c)
                .collect(Collectors.joining())
        );
        out.add(stretch(w));
        out.add(leet(w));
        out.add(jamo(w));
        out.add("§l" + String.join("§c", cps));
        out.add(fullwidth(w));
        out.add(w.toUpperCase(java.util.Locale.ROOT));
        out.add("야 " + w + " 뭐함");
        out.add("x" + w + "y");
        out.add(w + "ㅋㅋ");
        out.add("다" + String.join(" ", cps) + "로");
        out.add("😀" + w + "😀");
        return List.copyOf(out);
    }

    static final List<String> EXTRA = List.of(
        "",
        " ",
        "****",
        "§c§l",
        "다시 발로 차",
        "10시 발 열차",
        "class",
        "assassin",
        "cocktail",
        "passion",
        "grass",
        "Scunthorpe",
        "analysis",
        "therapist",
        "Essex",
        "Sussex",
        "assignment",
        "classic",
        "bass guitar",
        "compass",
        "titan",
        "cumulative",
        "document",
        "scrap",
        "sextant",
        "pussycat",
        "cockpit",
        "dickens",
        "shitake mushrooms",
        "hello world",
        "hello qt",
        "it's ez",
        "GG EZ",
        "I said hi",
        "안녕하세요",
        "맛있는 사과",
        "시발점에서 출발",
        "시바견 귀여워",
        "미친 듯이",
        "봉하마을 여행",
        "김대중 대통령",
        "운지법",
        "딸딸이",
        "부엉이",
        "ㅋㅋㅋㅋ",
        "ㅎㅇ",
        "시 발ㅋㅋ",
        "시ㅋ발",
        "씨~발",
        "ㅆ.ㅂ",
        "f.u.c.k",
        "phuck",
        "f*ck",
        "&kHello",
        "§kHello",
        "시발 시발",
        "시@발",
        "시발",
        "ＳＩＢＡＬ",
        "ｓｉｂａｌ",
        "Ｆｕｃｋ you",
        "§cF§lU§rCK",
        "s1bal",
        "^ㅣ발",
        "/\\ㅣ발",
        "人ㅣ발",
        "ㅅ1발",
        "시이이이발",
        "ㅅㅣㅂㅏㄹ",
        "ass ass",
        "a s s",
        "as s",
        "asss",
        "aass",
        "glass",
        "a$$",
        "@ss",
        "4ss hole",
        "you are an ass.",
        "jackass!",
        "니 애미",
        "애미야 밥줘",
        "닥쳐라",
        "ㅗㅗ",
        "ㅗ ㅗ",
        "Wtf?",
        "hentai anime",
        "sex education",
        "Sexy",
        "fuck§r",
        "§afuck",
        "f§au§bc§ck",
        "f u c k i n g",
        "fuckfuck",
        "시발시발",
        "야라이병a신d쓰레fdf기",
        "새a끼",
        "병 a 신",
        "욕이나 패드립보다",
        "병먹금",
        "장애인섀끼야",
        "친구없는새기야",
        "비응신능아",
        "뭔 개븅이",
        "니 어마이 대가리",
        "너 조같으라 하는거야",
        "일본에서 ㅈ박아서",
        "새 끼야",
        "병ab신",
        "븅븅신신",
        "물걸레에 시발",
        "씌발",
        "미췬",
        "병쉰",
        "뉘미",
        "쌔끼야",
        "삼시세끼",
        "엄마의 요리",
        "의사 선생님",
        "시발점아 꺼져",
        "시.발.점",
        "어려운지 모르겠다",
        "운지했네",
        "마이애미",
        "물을 빨아들이는",
        "거래에 참여"
    );

    @Test
    void filterOutputMatchesGolden() throws IOException {
        List<String> lines = defaultCsvLines();
        MessageFilter.Patterns patterns = compile(lines);
        LinkedHashSet<String> inputs = new LinkedHashSet<>();
        for (String w : words(lines)) inputs.addAll(variants(w));
        inputs.addAll(EXTRA);

        List<String> actual = new ArrayList<>();
        for (String input : inputs) {
            actual.add(
                input +
                    "\t" +
                    describe(MessageFilter.filter(input, patterns, false, '*')) +
                    "\t" +
                    describe(MessageFilter.filter(input, patterns, true, '*')) +
                    "\t" +
                    describe(MessageFilter.filter(input, patterns, true, '#'))
            );
        }

        if (!Files.exists(GOLDEN)) {
            Files.write(GOLDEN, actual, StandardCharsets.UTF_8);
            fail("Golden file written to " + GOLDEN + ", rerun the tests");
        }
        List<String> expected = Files.readAllLines(GOLDEN, StandardCharsets.UTF_8);
        List<String> diffs = new ArrayList<>();
        for (int i = 0; i < Math.max(expected.size(), actual.size()); i++) {
            String e = i < expected.size() ? expected.get(i) : "<missing>";
            String a = i < actual.size() ? actual.get(i) : "<missing>";
            if (!e.equals(a)) diffs.add("line " + (i + 1) + "\n  expected: " + e + "\n  actual:   " + a);
        }
        if (!diffs.isEmpty()) {
            fail(
                diffs.size() + " golden mismatches:\n" + String.join("\n", diffs.subList(0, Math.min(30, diffs.size())))
            );
        }
    }
}
