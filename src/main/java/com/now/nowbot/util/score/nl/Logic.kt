package com.now.nowbot.util.score.nl;

import java.util.ArrayList;
import java.util.List;

import static com.now.nowbot.util.score.nl.Node.*;

final class Logic {
    private final List<Token> tokens = new ArrayList<>();
    private final List<Doubt> doubts = new ArrayList<>();
    private       int         pos;
    private       int         variant;

    static String gap(String text) {
        return Classifier.clean(text).replace('\u3001', ',').replace('\u3002', ';')
                .replaceAll("(?:只看|只要|只留|筛选|满足)(?=\\()|(?<=\\))(?:的成绩|的)$", "")
                .replaceAll("(?:不要|并非|非|不是|排除|不满足|不)(?=\\()", "!");
    }

    static String words(String gap) {
        return gap.replaceAll("[!()]", "");
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid or incomplete logical structure");
    }

    Node build(List<String> parts, List<String> inputs, List<Classifier.Prediction> predictions) {
        int count = parts.size() / 2;
        List<Node> atoms = new ArrayList<>();
        for (int i = 0; i < count; i++) atoms.add(Atoms.decode(inputs.get(2 * i), i + 1, predictions.get(2 * i)));
        for (int i = 0; i <= count; i++) {
            String gap = gap(parts.get(2 * i));
            while (gap.startsWith(")")) {
                tokens.add(new Token(")", 0, null));
                gap = gap.substring(1);
            }
            String words = words(gap);
            if (i == count) {
                if (!gap.matches("[,;]*")) throw invalid();
                break;
            }
            if (i > 0) {
                String relation = predictions.get(2 * i - 1).link();
                if (gap.equals("+") || (gap.isEmpty() && atoms.get(i - 1).field().equals("lazer") && atoms.get(i).field().equals("mod"))) {
                    relation = "AND";
                }
                if (words.contains("|") || words.contains("&")) {
                    relation = switch (words) {
                        case "||", "|" -> "OR";
                        case "&&", "&" -> "AND";
                        default -> throw invalid();
                    };
                }
                if (relation.equals("RANK_TAIL")) {
                    if (!Classifier.clean(parts.get(2 * i + 1)).equals("还是a") || !atoms.get(i).field().equals("rank"))
                        throw invalid();
                    atoms.set(i, atom("GE", i + 1, "rank", "A"));
                    relation = "LOCAL";
                }
                tokens.add(new Token(relation, i + 1, null));
            } else if (!words.matches("[,;]*(?:要么|既要)?")) throw invalid();
            if (!gap.startsWith(words)) throw invalid();
            for (int j = words.length(); j < gap.length(); j++) {
                char c = gap.charAt(j);
                if (c != '!' && c != '(') throw invalid();
                tokens.add(new Token(String.valueOf(c), 0, null));
            }
            tokens.add(new Token("ATOM", i + 1, atoms.get(i)));
        }
        Node local = parse(0);
        if (doubts.isEmpty()) return local;
        if (doubts.size() > 1 || local.uncertain()) return parse(2);
        Doubt d = doubts.get(0);
        return choice(d.id, d.reason, local, parse(1));
    }

    private Node parse(int variant) {
        pos = 0;
        this.variant = variant;
        Node root = expression(0);
        if (pos != tokens.size()) throw invalid();
        return root;
    }

    private Node term(int depth) {
        if (depth > 8 || pos >= tokens.size()) throw invalid();
        Token t = tokens.get(pos++);
        return switch (t.op) {
            case "!" -> not(term(depth + 1));
            case "(" -> {
                Node nested = expression(depth + 1);
                if (pos >= tokens.size() || !tokens.get(pos++).op.equals(")")) throw invalid();
                yield nested;
            }
            case "ATOM" -> {
                Node n = t.atom;
                if (!n.op().equals("CHOICE")) yield n;
                if (variant == 0) doubts.add(new Doubt(n.id(), n.value()));
                yield variant == 2 ? unknown(n.id(), "mod", n.value()) : n.children().get(variant);
            }
            default -> throw invalid();
        };
    }

    private Node expression(int depth) {
        List<Node> branches = new ArrayList<>();
        branches.add(term(depth));
        int focus = -1;
        while (pos < tokens.size() && !tokens.get(pos).op.equals(")")) {
            Token link = tokens.get(pos++);
            Node right = term(depth);
            String relation = link.op;
            if (relation.equals("OR")) {
                branches.add(right);
                focus = -1;
                continue;
            }
            int last = branches.size() - 1;
            if (relation.equals("PAUSE") && last > 0 && focus < 0) {
                if (variant == 0) doubts.add(new Doubt(link.id, "AMBIGUOUS_SCOPE"));
                if (variant == 1) relation = "GLOBAL";
                if (variant == 2)
                    right = unknown(link.id, right.field().isEmpty() ? "_" : right.field(), "AMBIGUOUS_SCOPE");
            }
            if (relation.equals("GLOBAL")) {
                Node all = group("OR", branches);
                branches.clear();
                branches.add(and(all, right));
                focus = -1;
            } else {
                if (relation.equals("FIRST")) focus = 0;
                if (relation.equals("LOCAL")) focus = last;
                int target = focus < 0 ? last : focus;
                branches.set(target, and(branches.get(target), right));
            }
        }
        return group("OR", branches);
    }

    private record Token(String op, int id, Node atom) {
    }

    private record Doubt(int id, String reason) {
    }
}
