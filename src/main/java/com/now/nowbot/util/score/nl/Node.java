package com.now.nowbot.util.score.nl;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public record Node(String op, int id, String field, String value, List<Node> children) {
    public Node {
        children = List.copyOf(children);
    }

    static Node atom(String op, int id, String field, String value) {
        return new Node(op, id, field, value, List.of());
    }

    static Node unknown(int id, String field, String reason) {
        return atom("UNKNOWN", id, field, reason);
    }

    static Node not(Node child) {
        return new Node("NOT", 0, "", "", List.of(child));
    }

    static Node group(String op, List<Node> children) {
        if (children.size() == 1) return children.get(0);
        List<Node> flat = new ArrayList<>();
        for (Node node : children) {
            if (node.op.equals(op)) flat.addAll(node.children);
            else flat.add(node);
        }
        return new Node(op, 0, "", "", flat);
    }

    static Node and(Node a, Node b) {
        return group("AND", List.of(a, b));
    }

    static Node choice(int id, String reason, Node local, Node global) {
        return new Node("CHOICE", id, "", reason, List.of(local, global));
    }

    boolean uncertain() {
        return op.equals("UNKNOWN") || op.equals("CHOICE") || children.stream().anyMatch(Node::uncertain);
    }

    boolean unsupported() {
        return (op.equals("UNKNOWN") && value.startsWith("UNSUPPORTED_")) || children.stream().anyMatch(Node::unsupported);
    }

    public String scoreIR() {
        return (unsupported() ? "UNSUPPORTED " : uncertain() ? "ASK " : "OK ") + this;
    }

    @Override
    public String toString() {
        String args = switch (op) {
            case "HAS_MOD", "MOD_ONE_OF", "MOD_POOL" -> id + "," + value;
            case "PP_MODS" -> Integer.toString(id);
            case "AND", "OR", "NOT" -> children.stream().map(Node::toString).collect(Collectors.joining(","));
            case "CHOICE" -> id + "," + value + "," + children.get(0) + "," + children.get(1);
            default -> id + "," + field + "," + value;
        };
        return op + "(" + args + ")";
    }
}
