package io.gitlab.icestom.icestom.command.helper;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.stream.Stream;

public interface FuzzyFinder {

    static @NotNull Stream<String> fzf(@NotNull Stream<String> stream, @Nullable String query, int n) {
        if (query == null || query.isBlank()) {
            return stream.limit(n);
        }
        final String q = query.strip().toLowerCase();

        return stream
                .map(s -> new Scored(s, score(s, q)))
                .filter(sc -> sc.score() > Integer.MIN_VALUE)
                .sorted(Comparator.comparingInt(Scored::score).reversed()
                        .thenComparingInt(sc -> sc.text().length())
                        .thenComparing(Scored::text))
                .limit(n)
                .map(Scored::text);
    }

    record Scored(String text, int score) {}

    int MATCH = 16;
    int CONSECUTIVE = 6;
    int GAP_START = 3;
    int GAP_EXT = 1;
    int NO_MATCH = Integer.MIN_VALUE;

    private static int score(String s, String q) {
        final int n = s.length(), m = q.length();
        if (m > n) return NO_MATCH;

        final String lower = s.toLowerCase();
        int[] prev = new int[n];
        int[] cur = new int[n];

        for (int i = 0; i < m; i++) {
            boolean any = false;
            for (int j = 0; j < n; j++) {
                cur[j] = NO_MATCH;
                if (lower.charAt(j) != q.charAt(i)) continue;

                int base = MATCH + boundaryBonus(s, j);
                int best = NO_MATCH;

                if (i == 0) {
                    best = base - Math.min(j, 3);
                } else {
                    for (int k = 0; k < j; k++) {
                        if (prev[k] == NO_MATCH) continue;
                        int gap = j - k - 1;
                        int v = prev[k] + base
                                + (gap == 0 ? CONSECUTIVE : -(GAP_START + (gap - 1) * GAP_EXT));
                        if (v > best) best = v;
                    }
                }
                cur[j] = best;
                if (best != NO_MATCH) any = true;
            }
            if (!any) return NO_MATCH;
            int[] t = prev; prev = cur; cur = t;
        }

        int result = NO_MATCH;
        for (int j = 0; j < n; j++) result = Math.max(result, prev[j]);
        return result;
    }

    private static int boundaryBonus(String s, int j) {
        if (j == 0) return 8;
        char p = s.charAt(j - 1), c = s.charAt(j);
        if (!Character.isLetterOrDigit(p)) return 8;
        if (Character.isLowerCase(p) && Character.isUpperCase(c)) return 6;
        if (!Character.isDigit(p) && Character.isDigit(c)) return 3;
        return 0;
    }
}