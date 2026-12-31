package com.now.nowbot.util.score.nl;

import ai.onnxruntime.OrtException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

public final class ScoreNL implements AutoCloseable {
    private final Classifier model;

    public ScoreNL() throws IOException, OrtException {
        try (var in = ScoreNL.class.getResourceAsStream("/static/onnx/scorenl.onnx")) {
            if (in == null) throw new IOException("Missing classpath resource: static/onnx/scorenl.onnx");
            model = new Classifier(in.readAllBytes());
        }
    }

    private static int inspect(Node n, int depth, BitSet ids) {
        if (depth > 8) throw new IllegalArgumentException("Tree depth exceeds 8");
        if (n.id() > 0) ids.set(n.id());
        int size = 1;
        for (Node child : n.children()) size += inspect(child, depth + 1, ids);
        return size;
    }

    public Result parse(String raw) throws OrtException {
        return infer(model.segmenter.split(raw));
    }

    public Result parseParts(List<String> parts) throws OrtException {
        if (parts.size() > 33 || parts.stream().anyMatch(s -> s.length() > 512))
            throw new IllegalArgumentException("Input too long");
        var checked = model.segmenter.split(String.join("", parts));
        if (!checked.equals(parts)) throw new IllegalArgumentException("Segmenter version mismatch");
        return infer(checked);
    }

    private Result infer(List<String> parts) throws OrtException {
        if (parts.size() > 33) throw new IllegalArgumentException("More than 16 parts");
        List<String> inputs = new ArrayList<>();
        for (int i = 1; i < parts.size() - 1; i++) {
            String s = parts.get(i);
            if ((i & 1) == 1) {
                String normalized = Mods.aliases(s);
                inputs.add(i == 1 ? normalized : Atoms.contextualInput(parts.get(i - 2), Logic.gap(parts.get(i - 1)), normalized));
            } else if (Classifier.clean(parts.get(i + 1)).startsWith("还是")) {
                inputs.add("~:" + String.join("", parts.subList(i - 2, Math.min(i + 4, parts.size()))));
            } else inputs.add("~" + Logic.words(Logic.gap(s)));
        }
        Node root = new Logic().build(parts, inputs, model.classify(inputs));
        List<Node> trees = root.op().equals("CHOICE") ? root.children() : List.of(root);
        for (Node tree : trees) {
            BitSet ids = new BitSet();
            if (inspect(tree, 1, ids) > 64 || ids.cardinality() != parts.size() / 2) {
                throw new IllegalArgumentException("Incomplete or oversized tree");
            }
        }
        return new Result(parts, root, Preview.from(root));
    }

    @Override
    public void close() throws OrtException {
        model.close();
    }

    public record Span(int start, int end, String text) {
    }

    public record Result(List<String> parts, Node root, Preview preview) {
        public String scoreIR() {
            return root.scoreIR();
        }

        public Span span(int id) {
            if (id < 1 || id > parts.size() / 2) throw new IllegalArgumentException("Unknown part");
            int index = 2 * id - 1;
            int start = parts.subList(0, index).stream().mapToInt(String::length).sum();
            String text = parts.get(index);
            return new Span(start, start + text.length(), text);
        }
    }
}
