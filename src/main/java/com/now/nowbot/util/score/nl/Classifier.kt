package com.now.nowbot.util.score.nl;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Classifier implements AutoCloseable {
    static final         Pattern              NUMBER    = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");
    private static final OrtEnvironment       ENV       = OrtEnvironment.getEnvironment();
    private static final Pattern              BLANK     = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern              JUDGEMENT = Pattern.compile("50|100|200|300|320");
    final                Segmenter            segmenter;
    private final        OrtSession           session;
    private final        Map<String, Integer> vocab     = new HashMap<>();
    private final        String[]             fields, actions, links;

    Classifier(byte[] model) throws OrtException {
        try (var options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(1);
            options.setInterOpNumThreads(1);
            session = ENV.createSession(model, options);
        }
        try {
            var meta = session.getMetadata().getCustomMetadata();
            if (!List.of("scorenl-1", "scorenl-1.1").contains(meta.getOrDefault("version", ""))) {
                throw new IllegalArgumentException("Not a supported ScoreNL model");
            }
            for (String gram : meta.get("vocab").split("\n")) vocab.put(gram, vocab.size() + 1);
            fields = meta.get("field").split("\n");
            actions = meta.get("action").split("\n");
            links = meta.get("link").split("\n");
            segmenter = new Segmenter(meta.get("connectors").split("\n"));
        } catch (RuntimeException | OrtException e) {
            session.close();
            throw e;
        }
    }

    static String clean(String text) {
        return BLANK.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)).replaceAll("");
    }

    static boolean judgement(String text, Matcher m) {
        if (!JUDGEMENT.matcher(m.group()).matches()) return false;
        String left = text.substring(0, m.start()).stripTrailing(), right = text.substring(m.end()).stripLeading();
        return left.endsWith("n") || left.endsWith("count") || (left.endsWith("判定") && !left.matches(".*[0-9]判定")) || right.startsWith("判定")
                || right.startsWith("的个数") || right.startsWith("的数量") || right.startsWith("的次数")
                || right.startsWith("判的个数") || right.startsWith("判数");
    }

    private static int best(float[] logits) {
        int best = 0;
        for (int i = 0; i < logits.length; i++) {
            if (!Float.isFinite(logits[i])) throw new IllegalStateException("Non-finite ONNX output");
            if (logits[i] > logits[best]) best = i;
        }
        return best;
    }

    private static double score(float[] logits, int best) {
        double sum = 0;
        for (float v : logits) sum += Math.exp(v - logits[best]);
        return 1.0 / sum;
    }

    private List<Integer> encode(String raw) {
        String text = Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        Matcher m = NUMBER.matcher(text);
        StringBuilder word = new StringBuilder("^");
        while (m.find()) m.appendReplacement(word, judgement(text, m) ? m.group() : "#");
        String compact = BLANK.matcher(m.appendTail(word).append('$')).replaceAll("");
        List<Integer> ids = new ArrayList<>();
        for (int n = 1; n <= 3; n++) {
            for (int i = 0; i + n <= compact.length(); i++) {
                Integer id = vocab.get(compact.substring(i, i + n));
                if (id != null) ids.add(id);
            }
        }
        return ids;
    }

    List<Prediction> classify(List<String> text) throws OrtException {
        var ids = text.stream().map(this::encode).toList();
        int width = ids.stream().mapToInt(List::size).max().orElseThrow() + 1;
        long[][] values = new long[ids.size()][width];
        for (int i = 0; i < ids.size(); i++) {
            for (int j = 0; j < ids.get(i).size(); j++) values[i][j] = ids.get(i).get(j);
        }
        try (var input = OnnxTensor.createTensor(ENV, values);
             var result = session.run(Map.of("tokens", input))) {
            float[][] field = (float[][]) result.get("field").orElseThrow().getValue();
            float[][] action = (float[][]) result.get("action").orElseThrow().getValue();
            float[][] link = (float[][]) result.get("link").orElseThrow().getValue();
            List<Prediction> predictions = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) {
                int f = best(field[i]), a = best(action[i]);
                predictions.add(new Prediction(fields[f], actions[a], links[best(link[i])],
                        score(field[i], f), score(action[i], a)));
            }
            return predictions;
        }
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }

    record Prediction(String field, String action, String link, double fieldScore, double actionScore) {
    }
}
