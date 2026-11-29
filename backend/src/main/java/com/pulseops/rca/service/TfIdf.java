package com.pulseops.rca.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * TF-IDF vectors with cosine similarity over short incident texts (titles, summaries, metrics,
 * error shapes, hypotheses, resolution notes). Small and dependency-free: an organization has
 * at most a few hundred past incidents to compare with.
 */
public final class TfIdf {

    private static final Set<String> STOP = Set.of("a", "an", "and", "are", "as", "at", "be", "by", "for", "from",
            "has", "have", "in", "into", "is", "it", "its", "of", "on", "or", "than", "that", "the", "their", "this",
            "to", "was", "were", "with", "after", "before", "far", "above", "below", "usual", "ms", "n", "id",
            "value", "score", "robust", "z");

    public record Match(String id, double similarity, List<String> sharedTerms) {
    }

    private TfIdf() {
    }

    public static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String raw : text.toLowerCase(Locale.ROOT).split("[^a-z0-9_]+")) {
            if (raw.length() < 2 || STOP.contains(raw) || raw.chars().allMatch(Character::isDigit)) {
                continue;
            }
            out.add(raw);
        }
        return out;
    }

    /** Documents most similar to the query, best first, at or above {@code minSimilarity}. */
    public static List<Match> rank(String query, Map<String, String> documents, double minSimilarity, int limit) {
        if (documents.isEmpty()) {
            return List.of();
        }
        Map<String, Map<String, Integer>> counts = new HashMap<>();
        Map<String, Integer> documentFrequency = new HashMap<>();
        for (Map.Entry<String, String> d : documents.entrySet()) {
            Map<String, Integer> tf = termCounts(tokens(d.getValue()));
            counts.put(d.getKey(), tf);
            tf.keySet().forEach(t -> documentFrequency.merge(t, 1, Integer::sum));
        }
        int n = documents.size() + 1; // the query counts as a document for IDF
        Map<String, Integer> queryCounts = termCounts(tokens(query));
        queryCounts.keySet().forEach(t -> documentFrequency.merge(t, 1, Integer::sum));
        Map<String, Double> q = weights(queryCounts, documentFrequency, n);
        List<Match> matches = new ArrayList<>();
        for (Map.Entry<String, Map<String, Integer>> d : counts.entrySet()) {
            Map<String, Double> v = weights(d.getValue(), documentFrequency, n);
            double sim = cosine(q, v);
            if (sim >= minSimilarity) {
                List<String> shared = q.keySet().stream().filter(v::containsKey)
                        .sorted(Comparator.comparingDouble((String t) -> q.get(t) * v.get(t)).reversed())
                        .limit(5).toList();
                matches.add(new Match(d.getKey(), Math.round(sim * 100) / 100.0, shared));
            }
        }
        matches.sort(Comparator.comparingDouble(Match::similarity).reversed().thenComparing(Match::id));
        return List.copyOf(matches.subList(0, Math.min(limit, matches.size())));
    }

    private static Map<String, Integer> termCounts(List<String> tokens) {
        Map<String, Integer> tf = new HashMap<>();
        tokens.forEach(t -> tf.merge(t, 1, Integer::sum));
        return tf;
    }

    /** Sublinear TF × smoothed IDF. */
    private static Map<String, Double> weights(Map<String, Integer> tf, Map<String, Integer> df, int n) {
        Map<String, Double> w = new HashMap<>();
        tf.forEach((term, count) -> {
            double idf = Math.log((1.0 + n) / (1.0 + df.getOrDefault(term, 0))) + 1.0;
            w.put(term, (1 + Math.log(count)) * idf);
        });
        return w;
    }

    static double cosine(Map<String, Double> a, Map<String, Double> b) {
        double dot = 0;
        for (Map.Entry<String, Double> e : a.entrySet()) {
            Double other = b.get(e.getKey());
            if (other != null) {
                dot += e.getValue() * other;
            }
        }
        double na = Math.sqrt(a.values().stream().mapToDouble(x -> x * x).sum());
        double nb = Math.sqrt(b.values().stream().mapToDouble(x -> x * x).sum());
        return na == 0 || nb == 0 ? 0 : dot / (na * nb);
    }
}
