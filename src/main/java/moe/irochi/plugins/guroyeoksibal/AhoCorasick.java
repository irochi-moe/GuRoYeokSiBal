package moe.irochi.plugins.guroyeoksibal;

import java.util.*;

public final class AhoCorasick {

    private static final int ROOT = 0;

    private final List<Map<Character, Integer>> goTo;
    private final int[] failure;
    // 이 상태에서 끝나는 패턴의 길이, 없으면 0
    private final int[] outputLength;
    private final int[] outputLink;

    private AhoCorasick(List<Map<Character, Integer>> goTo, int[] failure, int[] outputLength, int[] outputLink) {
        this.goTo = goTo;
        this.failure = failure;
        this.outputLength = outputLength;
        this.outputLink = outputLink;
    }

    public static AhoCorasick build(Collection<String> patterns) {
        List<Map<Character, Integer>> goTo = new ArrayList<>();
        goTo.add(new HashMap<>());
        List<Integer> outLen = new ArrayList<>();
        outLen.add(0);
        int stateCount = 1;

        for (String pattern : patterns) {
            if (pattern.isEmpty()) continue;
            int state = ROOT;
            for (int i = 0; i < pattern.length(); i++) {
                char c = pattern.charAt(i);
                Integer next = goTo.get(state).get(c);
                if (next == null) {
                    next = stateCount++;
                    goTo.get(state).put(c, next);
                    goTo.add(new HashMap<>());
                    outLen.add(0);
                }
                state = next;
            }
            outLen.set(state, pattern.length());
        }

        int[] outputLength = outLen.stream().mapToInt(Integer::intValue).toArray();
        int[] failure = new int[stateCount];
        int[] outputLink = new int[stateCount];
        // 깊이 1 상태의 failure와 outputLink는 기본값 ROOT 그대로
        Queue<Integer> queue = new ArrayDeque<>(goTo.get(ROOT).values());

        while (!queue.isEmpty()) {
            int u = queue.poll();
            for (Map.Entry<Character, Integer> entry : goTo.get(u).entrySet()) {
                char c = entry.getKey();
                int v = entry.getValue();
                queue.add(v);

                int f = failure[u];
                while (f != ROOT && !goTo.get(f).containsKey(c)) {
                    f = failure[f];
                }
                Integer fTarget = goTo.get(f).get(c);
                failure[v] = fTarget != null ? fTarget : ROOT;
                outputLink[v] = outputLength[failure[v]] > 0 ? failure[v] : outputLink[failure[v]];
            }
        }

        return new AhoCorasick(goTo, failure, outputLength, outputLink);
    }

    public List<int[]> findMatches(String text) {
        List<int[]> matches = new ArrayList<>();
        int state = ROOT;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            Integer next = goTo.get(state).get(c);
            while (next == null && state != ROOT) {
                state = failure[state];
                next = goTo.get(state).get(c);
            }
            state = next != null ? next : ROOT;
            for (int s = outputLength[state] > 0 ? state : outputLink[state]; s != ROOT; s = outputLink[s]) {
                matches.add(new int[] { i - outputLength[s] + 1, i + 1 });
            }
        }
        if (matches.size() > 1) {
            matches.sort(Comparator.comparingInt(m -> m[0]));
        }
        return matches;
    }
}
