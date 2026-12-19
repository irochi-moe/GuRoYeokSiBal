package moe.irochi.plugins.guroyeoksibal;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntPredicate;

public final class MessageFilter {

    public record Result(String replacement, String matchedPattern) {}

    // dedupeOnly: 반복 글자를 합쳐야만 나오는 패턴("ass"→"as"). 실제로 글자가 합쳐진 구간에서만 인정
    // allow: 예외 단어("!시발점"). 원문에 그대로 적힌 예외 단어 안의 매치는 욕설로 보지 않음
    public record Patterns(AhoCorasick matcher, Set<String> dedupeOnly, AhoCorasick allow) {}

    // 글자가 같아도 원문 위치 대응(합쳐진 글자 등)이 다르면 판정이 달라지므로, 위치까지 같아야 같은 변형
    private record Variant(String text, int[] toNorm, int[] toNormEnd, boolean[] head) {
        @Override
        public boolean equals(Object o) {
            return (
                o instanceof Variant v &&
                text.equals(v.text) &&
                Arrays.equals(toNorm, v.toNorm) &&
                Arrays.equals(toNormEnd, v.toNormEnd) &&
                Arrays.equals(head, v.head)
            );
        }

        @Override
        public int hashCode() {
            return text.hashCode();
        }
    }

    private static final String[] JONG_TO_CHO = {
        "",
        "\u1100", // ㄱ
        "\u1101", // ㄲ
        "\u1100\u1109", // ㄳ
        "\u1102", // ㄴ
        "\u1102\u110C", // ㄵ
        "\u1102\u1112", // ㄶ
        "\u1103", // ㄷ
        "\u1105", // ㄹ
        "\u1105\u1100", // ㄺ
        "\u1105\u1106", // ㄻ
        "\u1105\u1107", // ㄼ
        "\u1105\u1109", // ㄽ
        "\u1105\u1110", // ㄾ
        "\u1105\u1111", // ㄿ
        "\u1105\u1112", // ㅀ
        "\u1106", // ㅁ
        "\u1107", // ㅂ
        "\u1107\u1109", // ㅄ
        "\u1109", // ㅅ
        "\u110A", // ㅆ
        "\u110B", // ㅇ
        "\u110C", // ㅈ
        "\u110E", // ㅊ
        "\u110F", // ㅋ
        "\u1110", // ㅌ
        "\u1111", // ㅍ
        "\u1112", // ㅎ
    };

    private MessageFilter() {}

    public static List<String> csvWords(String line) {
        line = line.replace("\uFEFF", "");
        if (normalize(line).trim().startsWith("#")) return List.of();
        return Arrays.stream(line.split(","))
            .map(token -> normalize(token).trim())
            .filter(word -> !word.isEmpty())
            .toList();
    }

    public static String normalize(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private static List<String> foldRoots(String base) {
        return List.of(base, foldLeet(base), foldHangulLeet(base));
    }

    public static List<String> patternVariants(String word) {
        LinkedHashSet<String> variants = new LinkedHashSet<>();
        for (String root : foldRoots(foldWord(word))) {
            variants.add(root);
            // "&k"에서 기호를 빼면 "k" 한 글자가 금칙어가 됨
            if (startsAndEndsWithLetter(root)) {
                variants.add(stripText(root));
            }
        }
        variants.remove("");
        return List.copyOf(variants);
    }

    public static List<String> dedupedVariants(String word) {
        LinkedHashSet<String> variants = new LinkedHashSet<>();
        for (String root : foldRoots(foldWord(word))) {
            variants.add(dedupeText(root));
        }
        variants.remove("");
        return List.copyOf(variants);
    }

    // csv 단어가 예외 단어("!시발점")면 그 패턴을, 금칙어면 null을 돌려줌
    static String allowPattern(String word) {
        return word.startsWith("!") ? foldWord(word.substring(1).trim()) : null;
    }

    private static String foldWord(String word) {
        return fold(normalize(word)).text();
    }

    private static boolean startsAndEndsWithLetter(String text) {
        return (
            !text.isEmpty() &&
            Character.isLetter(text.codePointAt(0)) &&
            Character.isLetter(text.codePointBefore(text.length()))
        );
    }

    public static Result filter(String message, Patterns patterns, boolean replaceMode, char replaceChar) {
        String normalized = normalize(message);
        Variant base = fold(normalized);

        List<String> roots = new ArrayList<>(foldRoots(base.text()));
        // ㅟ·ㅢ→ㅣ는 채팅에만 적용("씌발", "미췬"). 패턴까지 바꾸면 "뒤져"가 "디져트"를 막음
        roots.add(base.text().replace('ᅱ', 'ᅵ').replace('ᅴ', 'ᅵ'));

        Set<Variant> variants = new LinkedHashSet<>();
        for (String rootText : roots) {
            Variant root = new Variant(rootText, base.toNorm(), base.toNormEnd(), base.head());
            if (variants.add(root)) {
                variants.add(strip(root));
                variants.add(stripInsideHangul(root));
                variants.add(dedupe(root));
            }
        }

        List<int[]> allowed = null;
        String matchedPattern = null;
        boolean[] mask = replaceMode ? new boolean[normalized.length()] : null;
        for (Variant v : variants) {
            for (int[] m : patterns.matcher().findMatches(v.text())) {
                String pattern = v.text().substring(m[0], m[1]);
                if (patterns.dedupeOnly().contains(pattern) && !hasMerged(v, m)) continue;
                if (!isValidMatch(v, m, normalized)) continue;
                if (allowed == null) allowed = allowedSpans(base, patterns.allow());
                int from = v.toNorm()[m[0]];
                // 합쳐진 뒤 글자("물걸레에"의 "에")는 가릴 때만 포함하고 예외 범위 판정에서는 뺌
                if (isAllowed(allowed, from, v.toNorm()[m[1] - 1])) continue;
                int to = v.toNormEnd()[m[1] - 1];
                if (matchedPattern == null) {
                    matchedPattern = pattern;
                }
                if (!replaceMode) {
                    return new Result(null, matchedPattern);
                }
                for (int j = from; j <= to; j++) {
                    mask[j] = true;
                }
            }
        }
        if (matchedPattern == null) return null;

        String rebuilt =
            message.equals(normalized) && message.length() == message.codePointCount(0, message.length())
                ? null
                : rebuild(message, normalized, mask, replaceChar);
        if (rebuilt == null) rebuilt = maskNormalized(normalized, mask, replaceChar);
        // 가려도 정규화하면 그대로인 경우(replace-char 자체가 금칙어 등)는 가릴 수 없으니 차단
        if (normalize(rebuilt).equals(normalized)) return new Result(null, matchedPattern);
        // 가린 자리 양옆이 다시 욕설로 이어지면("시시발발" -> "시**발") 더 바뀌지 않을 때까지 다시 가림
        // shortcut: 다시 가릴 때마다 재귀 1단계. 채팅(256자)엔 충분, 플러그인이 수천 자를 Player.chat으로 보내면 스택 초과 가능
        Result again = filter(rebuilt, patterns, true, replaceChar);
        return new Result(again == null || again.replacement() == null ? rebuilt : again.replacement(), matchedPattern);
    }

    private static List<int[]> allowedSpans(Variant base, AhoCorasick allow) {
        List<int[]> spans = new ArrayList<>();
        for (int[] m : allow.findMatches(base.text())) {
            if (base.head()[m[0]] && (m[1] == base.text().length() || base.head()[m[1]])) {
                spans.add(new int[] { base.toNorm()[m[0]], base.toNorm()[m[1] - 1] });
            }
        }
        return spans;
    }

    private static boolean isAllowed(List<int[]> allowed, int from, int to) {
        for (int[] a : allowed) {
            if (a[0] <= from && to <= a[1]) return true;
        }
        return false;
    }

    private static String maskNormalized(String normalized, boolean[] mask, char replaceChar) {
        StringBuilder sb = new StringBuilder(normalized.length());
        for (int i = 0; i < normalized.length(); i++) {
            sb.append(mask[i] ? replaceChar : normalized.charAt(i));
        }
        return sb.toString();
    }

    // 한 음절 안에서는 같은 자모가 연달아 나오지 않아서, 합쳐진 글자만 toNormEnd가 toNorm보다 뒤를 가리킴
    private static boolean hasMerged(Variant v, int[] m) {
        for (int k = m[0]; k < m[1]; k++) {
            if (v.toNormEnd()[k] != v.toNorm()[k]) return true;
        }
        return false;
    }

    private static boolean isValidMatch(Variant v, int[] m, String normalized) {
        int[] toNorm = v.toNorm();
        int end = v.toNormEnd()[m[1] - 1] + 1;
        if (m[0] > 0 && !v.head()[m[0]]) return false;
        if (m[1] < v.text().length() && !v.head()[m[1]]) return false;
        boolean spaced = false;
        outer: for (int j = m[0]; j < m[1] - 1; j++) {
            for (int p = toNorm[j] + 1; p < toNorm[j + 1]; p++) {
                char c = normalized.charAt(p);
                if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                    spaced = true;
                    break outer;
                }
            }
        }
        // 띄어 쓴 매치("쒸 발")는 앞뒤에 단어 글자가 붙어 있으면 오탐("다시 발로", "10시 발 열차")으로 보고 버림
        if (spaced) {
            // 초성 욕설("ㅈ ㄴ")은 옆에 붙은 홑자모도 단어 글자로 봄: "ㅇㅈ ㄴㄴ"(인정 노노).
            // 웃음·울음 자모(ㅋㅎㅠㅜ)는 빼야 "ㅅ ㅂㅋㅋ"가 막힘
            IntPredicate wordChar = isLoneJamo(v, m)
                ? cp -> Character.isLetterOrDigit(cp) && "\u110F\u1112\u1172\u116E".indexOf(cp) < 0 // ㅋㅎㅠㅜ
                : MessageFilter::isWordChar;
            if (letterBefore(normalized, toNorm[m[0]], wordChar)) return false;
            if (letterAfter(normalized, end, wordChar)) return false;
        }
        if (isAsciiLetters(v.text(), m[0], m[1])) {
            if (letterBefore(normalized, toNorm[m[0]], MessageFilter::isAsciiLetter)) return false;
            if (letterAfter(normalized, end, MessageFilter::isAsciiLetter)) return false;
        }
        return true;
    }

    private static boolean isLoneJamo(Variant v, int[] m) {
        for (int k = m[0]; k < m[1]; k++) {
            if (!isJamo(v.text().charAt(k)) || !v.head()[k]) return false;
            if (k + 1 < v.text().length() && !v.head()[k + 1]) return false;
        }
        return true;
    }

    private static boolean letterBefore(String normalized, int idx, IntPredicate isLetter) {
        int p = idx;
        while (p >= 2 && normalized.charAt(p - 2) == '§' && isLegacyCode(normalized.charAt(p - 1))) {
            p -= 2;
        }
        return p > 0 && isLetter.test(normalized.codePointBefore(p));
    }

    private static boolean letterAfter(String normalized, int idx, IntPredicate isLetter) {
        int q = idx;
        while (q + 1 < normalized.length() && normalized.charAt(q) == '§' && isLegacyCode(normalized.charAt(q + 1))) {
            q += 2;
        }
        return q < normalized.length() && isLetter.test(normalized.codePointAt(q));
    }

    // 홑자모("ㅋㅋ")는 단어 경계로 치지 않음. "시 발ㅋㅋ" 우회 방지
    private static boolean isWordChar(int cp) {
        if (
            (cp >= 0x1100 && cp <= 0x11FF) ||
            (cp >= 0x3130 && cp <= 0x318F) ||
            (cp >= 0xA960 && cp <= 0xA97F) ||
            (cp >= 0xD7B0 && cp <= 0xD7FF)
        ) return false;
        return Character.isLetterOrDigit(cp);
    }

    private static boolean isAsciiLetter(int cp) {
        return (cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z');
    }

    private static boolean isAsciiLetters(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (c < 'a' || c > 'z') return false;
        }
        return true;
    }

    private static String rebuild(String original, String normalized, boolean[] mask, char replaceChar) {
        StringBuilder sb = new StringBuilder(original.length());
        int ni = 0;
        for (int oi = 0; oi < original.length(); ) {
            int windowEnd = oi;
            String folded = null;
            for (int w = 0; w < 4 && windowEnd < original.length(); w++) {
                windowEnd += Character.charCount(original.codePointAt(windowEnd));
                String candidate = normalize(original.substring(oi, windowEnd));
                // 대소문자 무시: 소문자 변환이 문맥에 따라 다른 글자(어말 Σ→ς)도 맞춰 봄
                if (normalized.regionMatches(true, ni, candidate, 0, candidate.length())) {
                    folded = candidate;
                    break;
                }
            }
            if (folded == null) {
                return null;
            }
            boolean masked = false;
            for (int k = 0; k < folded.length(); k++) {
                if (mask[ni + k]) {
                    masked = true;
                    break;
                }
            }
            if (masked) {
                sb.append(replaceChar);
            } else {
                sb.append(original, oi, windowEnd);
            }
            ni += folded.length();
            oi = windowEnd;
        }
        return ni == normalized.length() ? sb.toString() : null;
    }

    private static Variant fold(String normalized) {
        StringBuilder sb = new StringBuilder(normalized.length());
        int[] map = new int[normalized.length() * 4 + 1];
        boolean[] head = new boolean[normalized.length() * 4 + 1];
        int lastSource = -1;
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c == '§' && i + 1 < normalized.length() && isLegacyCode(normalized.charAt(i + 1))) {
                i++;
                continue;
            }
            if (c >= 0xAC00 && c <= 0xD7A3) {
                int s = c - 0xAC00;
                head[sb.length()] = lastSource != i;
                lastSource = i;
                map[sb.length()] = i;
                sb.append((char) (0x1100 + s / 588));
                map[sb.length()] = i;
                sb.append((char) (0x1161 + (s % 588) / 28));
                int t = s % 28;
                if (t > 0) {
                    for (char j : JONG_TO_CHO[t].toCharArray()) {
                        map[sb.length()] = i;
                        sb.append(j);
                    }
                }
            } else if (c >= 0x11A8 && c <= 0x11C2) {
                for (char j : JONG_TO_CHO[c - 0x11A7].toCharArray()) {
                    head[sb.length()] = lastSource != i;
                    lastSource = i;
                    map[sb.length()] = i;
                    sb.append(j);
                }
            } else {
                head[sb.length()] = lastSource != i;
                lastSource = i;
                map[sb.length()] = i;
                sb.append(c);
            }
        }
        int[] toNorm = Arrays.copyOf(map, sb.length());
        return new Variant(sb.toString(), toNorm, toNorm, Arrays.copyOf(head, sb.length()));
    }

    private static Variant strip(Variant v) {
        String text = v.text();
        StringBuilder sb = new StringBuilder(text.length());
        int[] map = new int[text.length()];
        int[] end = new int[text.length()];
        boolean[] head = new boolean[text.length()];
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int cc = Character.charCount(cp);
            if (Character.isLetter(cp)) {
                for (int k = 0; k < cc; k++) {
                    head[sb.length()] = v.head()[i + k];
                    map[sb.length()] = v.toNorm()[i + k];
                    end[sb.length()] = v.toNormEnd()[i + k];
                    sb.append(text.charAt(i + k));
                }
            }
            i += cc;
        }
        return new Variant(
            sb.toString(),
            Arrays.copyOf(map, sb.length()),
            Arrays.copyOf(end, sb.length()),
            Arrays.copyOf(head, sb.length())
        );
    }

    // 한글 사이에 공백 없이 끼운 글자 하나("병a신", "시ㅋ발")를 뺌. 숫자·기호는 strip이 빼고, 영문자와 홑자모는 여기서만 뺌.
    // 여러 글자를 빼면 "임시NPC발견", "10시KTX발 열차"와 URL이 걸림
    private static Variant stripInsideHangul(Variant v) {
        String text = v.text();
        boolean[] drop = null;
        for (int i = 1; i + 1 < text.length(); i++) {
            if (!isWedged(v, i)) continue;
            if (drop == null) drop = new boolean[text.length()];
            drop[i] = true;
        }
        if (drop == null) return v;

        StringBuilder sb = new StringBuilder(text.length());
        int[] map = new int[text.length()];
        int[] end = new int[text.length()];
        boolean[] head = new boolean[text.length()];
        for (int i = 0; i < text.length(); i++) {
            if (drop[i]) continue;
            head[sb.length()] = v.head()[i];
            map[sb.length()] = v.toNorm()[i];
            end[sb.length()] = v.toNormEnd()[i];
            sb.append(text.charAt(i));
        }
        return new Variant(
            sb.toString(),
            Arrays.copyOf(map, sb.length()),
            Arrays.copyOf(end, sb.length()),
            Arrays.copyOf(head, sb.length())
        );
    }

    private static boolean isWedged(Variant v, int i) {
        String text = v.text();
        char c = text.charAt(i);
        if (!isJamo(text.charAt(i - 1)) || !isJamo(text.charAt(i + 1))) return false;
        if (!isJamo(c)) return !Character.isWhitespace(c);
        // 홑자모는 앞뒤가 모두 온전한 음절일 때만: 앞 글자는 음절의 끝, 뒤 글자는 두 자모 이상인 음절의 시작
        boolean[] head = v.head();
        return head[i] && head[i + 1] && !head[i - 1] && i + 2 < text.length() && !head[i + 2];
    }

    private static Variant dedupe(Variant v) {
        String text = v.text();
        StringBuilder sb = new StringBuilder(text.length());
        int[] map = new int[text.length()];
        int[] end = new int[text.length()];
        boolean[] head = new boolean[text.length()];
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char prev = sb.length() > 0 ? sb.charAt(sb.length() - 1) : 0;
            if (sb.length() > 0 && (c == prev || (c == 'ᄋ' && i + 1 < text.length() && text.charAt(i + 1) == prev))) {
                end[sb.length() - 1] = v.toNormEnd()[i];
                continue;
            }
            head[sb.length()] = v.head()[i];
            map[sb.length()] = v.toNorm()[i];
            end[sb.length()] = v.toNormEnd()[i];
            sb.append(c);
        }
        return new Variant(
            sb.toString(),
            Arrays.copyOf(map, sb.length()),
            Arrays.copyOf(end, sb.length()),
            Arrays.copyOf(head, sb.length())
        );
    }

    private static String dedupeText(String text) {
        return dedupe(plain(text)).text();
    }

    private static String stripText(String text) {
        return strip(plain(text)).text();
    }

    private static Variant plain(String text) {
        boolean[] head = new boolean[text.length()];
        Arrays.fill(head, true);
        int[] toNorm = new int[text.length()];
        return new Variant(text, toNorm, toNorm, head);
    }

    private static String foldLeet(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            sb.append(foldLeetChar(text.charAt(i)));
        }
        return sb.toString();
    }

    private static String foldHangulLeet(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean slashPair =
                (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '\\') ||
                (c == '\\' && i > 0 && text.charAt(i - 1) == '/');
            sb.append(
                switch (c) {
                    case '^', '人' -> 'ᄉ';
                    case '@' -> 'ᄋ';
                    default -> slashPair ? 'ᄉ' : c;
                }
            );
        }
        for (int pass = 0; pass < 4; pass++) {
            boolean changed = false;
            for (int i = 0; i < sb.length(); i++) {
                char folded = foldHangulShapeChar(sb.charAt(i));
                if (folded == sb.charAt(i)) continue;
                if (
                    !isJamo(i > 0 ? sb.charAt(i - 1) : 0) && !isJamo(i + 1 < sb.length() ? sb.charAt(i + 1) : 0)
                ) continue;
                sb.setCharAt(i, folded);
                changed = true;
            }
            if (!changed) break;
        }
        return sb.toString();
    }

    private static char foldHangulShapeChar(char c) {
        return switch (c) {
            case '1', 'l', 'i', '|', '!' -> 'ᅵ'; // ㅣ
            case '0', 'o' -> 'ᄋ'; // ㅇ
            case 'h' -> 'ᅢ';
            default -> c;
        };
    }

    private static boolean isJamo(char c) {
        return c >= 0x1100 && c <= 0x11FF;
    }

    private static char foldLeetChar(char c) {
        return switch (c) {
            case '1', '!' -> 'i';
            case '0' -> 'o';
            case '3' -> 'e';
            case '4', '@' -> 'a';
            case '5', '$' -> 's';
            case '7' -> 't';
            default -> c;
        };
    }

    public static boolean isAllCaps(String message, int minLetters) {
        // 전각·수학 대문자(ＡＢＣ)도 욕설 필터처럼 NFKC로 일반 글자로 바꿔 셈
        String text = stripLegacyCodes(Normalizer.normalize(message, Normalizer.Form.NFKC));
        if (text.codePoints().anyMatch(cp -> Character.isLetter(cp) && (cp < 'A' || cp > 'Z'))) return false;
        return (
            text
                .chars()
                .filter(c -> c >= 'A' && c <= 'Z')
                .count() >= minLetters
        );
    }

    public static boolean isLegacyCode(char c) {
        return (
            (c >= '0' && c <= '9') ||
            (c >= 'a' && c <= 'f') ||
            (c >= 'A' && c <= 'F') ||
            (c >= 'k' && c <= 'o') ||
            (c >= 'K' && c <= 'O') ||
            c == 'r' ||
            c == 'R' ||
            c == 'x' ||
            c == 'X'
        );
    }

    public static String stripLegacyCodes(String s) {
        if (s.indexOf('§') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§' && i + 1 < s.length() && isLegacyCode(s.charAt(i + 1))) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
