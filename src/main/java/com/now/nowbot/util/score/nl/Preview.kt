package com.now.nowbot.util.score.nl;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public record Preview(String action, String cel, List<Integer> ids) {
    private static final List<String>        RANKS   = List.of("F", "D", "C", "B", "A", "S", "SH", "X", "XH");
    private static final List<String>        MODES   = List.of("OSU", "TAIKO", "CATCH", "MANIA");
    private static final Map<String, String> UNITS   = Map.of("DAY", "days", "MONTH", "months", "YEAR", "years");
    private static final Map<String, String> OPS     = Map.of(
            "GT", ">", "GE", ">=", "LT", "<", "LE", "<=", "EQ", "==", "NE", "!=");
    private static final Map<String, String> NEGATED = Map.of(
            "GT", "LE", "GE", "LT", "LT", "GE", "LE", "GT", "EQ", "NE", "NE", "EQ");

    public static Preview from(Node root) {
        Check check = new Check();
        Branch branch = new Branch();
        String cel = check.render(root, false, branch, false);
        if (!check.unsupported.isEmpty()) return issue("UNSUPPORTED", check.unsupported);
        if (!check.invalid.isEmpty()) return issue("INVALID_VALUE", check.invalid);
        Set<Integer> conflicts = new TreeSet<>();
        branch.check(List.of(), List.of(), conflicts);
        if (!conflicts.isEmpty()) return issue("CONFLICT", conflicts);
        if (!check.ask.isEmpty()) return issue("ASK", check.ask);
        return new Preview("PREVIEW", cel, List.of());
    }

    private static Preview issue(String action, Set<Integer> ids) {
        return new Preview(action, "", List.copyOf(ids));
    }

    private static BigDecimal decimal(String raw) {
        if (!raw.matches("[0-9]+(\\.[0-9]+)?")) throw new NumberFormatException();
        return new BigDecimal(raw);
    }

    private static String negate(String expr, boolean not) {
        return not ? "!(" + expr + ")" : expr;
    }

    // One extra marker distinguishes an exact set from the same set plus an unlisted mod.
    private static List<Set<String>> profiles() {
        List<Set<String>> profiles = new ArrayList<>();
        for (String hd : List.of("", "HD"))
            for (String difficulty : List.of("", "HR", "EZ")) {
                for (String rate : List.of("", "DT", "NC", "HT"))
                    for (String extra : List.of("", "*")) {
                        Set<String> profile = new TreeSet<>(List.of(hd, difficulty, rate, extra));
                        profile.remove("");
                        profiles.add(profile);
                    }
            }
        return profiles;
    }

    private static void checkRange(List<Test> group, Set<Integer> conflicts) {
        String field = group.get(0).field();
        boolean discrete = switch (field) {
            case "acc", "pp", "star", "bpm", "ar", "od", "cs", "hp" -> false;
            default -> true;
        };
        boolean nonnegative = discrete ? !field.startsWith("time:") : field.equals("acc");
        BigDecimal lo = nonnegative ? BigDecimal.ZERO : null;
        BigDecimal hi = switch (field) {
            case "rank" -> BigDecimal.valueOf(RANKS.size() - 1);
            case "mode" -> BigDecimal.valueOf(MODES.size() - 1);
            case "fc", "passed", "lazer", "acc" -> BigDecimal.ONE;
            default -> null;
        };
        int lowId = 0, highId = 0;
        // Treat strict bounds as closed bounds plus a hole at the endpoint, just like NE.
        Map<BigDecimal, Integer> excluded = new TreeMap<>();
        for (Test t : group) {
            BigDecimal v = t.value();
            if (t.op().equals("NE") || t.op().equals("GT") || t.op().equals("LT")) excluded.put(v, t.id());
            if (t.op().equals("GT") || t.op().equals("GE") || t.op().equals("EQ")) {
                if (lo == null || v.compareTo(lo) >= 0) {
                    lo = v;
                    lowId = t.id();
                }
            }
            if (t.op().equals("LT") || t.op().equals("LE") || t.op().equals("EQ")) {
                if (hi == null || v.compareTo(hi) <= 0) {
                    hi = v;
                    highId = t.id();
                }
            }
        }
        if (lo == null || hi == null) return;
        List<Integer> blocked = new ArrayList<>();
        while (lo.compareTo(hi) <= 0) {
            if ((!discrete && lo.compareTo(hi) < 0) || !excluded.containsKey(lo)) return;
            blocked.add(excluded.get(lo));
            lo = lo.add(BigDecimal.ONE);
        }
        if (lowId != 0) conflicts.add(lowId);
        if (highId != 0) conflicts.add(highId);
        conflicts.addAll(blocked);
    }

    private static final class Check {
        final Set<Integer> unsupported = new TreeSet<>();
        final Set<Integer> invalid     = new TreeSet<>();
        final Set<Integer> ask         = new TreeSet<>();

        String render(Node n, boolean not, Branch branch, boolean inAnd) {
            switch (n.op()) {
                case "NOT" -> {
                    return render(n.children().get(0), !not, branch, inAnd);
                }
                case "AND", "OR", "CHOICE" -> {
                    if (n.op().equals("CHOICE")) ask.add(n.id());
                    boolean and = n.op().equals("AND") != not;
                    StringJoiner group = new StringJoiner(and ? " && " : " || ");
                    for (Node child : n.children()) {
                        String part = render(child, not, and ? branch : branch.alternative(), and);
                        group.add(and ? part : "(" + part + ")");
                    }
                    return inAnd && !and ? "(" + group + ")" : group.toString();
                }
                case "UNKNOWN" -> {
                    if (n.value().equals("UNSUPPORTED_FIELD") || n.value().equals("UNSUPPORTED_INTENT")) {
                        unsupported.add(n.id());
                    } else ask.add(n.id());
                    return "";
                }
                case "HAS_MOD" -> {
                    if (!Mods.ACTIVE.contains(n.value())) return reject(unsupported, n);
                    branch.mods.add(new ModTest(n.id(), set -> set.contains(n.value()) != not));
                    return (not ? "!" : "") + "s.mods.exists(mod, mod.acronym == '" + n.value() + "')";
                }
                case "PP_MODS" -> {
                    if (!n.field().equals("mod") || !n.value().isEmpty() || !n.children().isEmpty())
                        return reject(invalid, n);
                    branch.tests.add(new Test(n.id(), "ppMods", "EQ", not ? BigDecimal.ZERO : BigDecimal.ONE));
                    if (not) branch.mods.add(new ModTest(n.id(), set -> !set.isEmpty()));
                    return negate(PpMods.CEL, not);
                }
                case "MOD_ONE_OF", "MOD_POOL" -> {
                    return selection(n, not, branch);
                }
                case "RECENT" -> {
                    String unit = UNITS.get(n.value());
                    if (unit == null || !n.field().matches("[0-9]+")) return reject(invalid, n);
                    int count;
                    try {
                        count = Integer.parseInt(n.field());
                    } catch (NumberFormatException e) {
                        return reject(invalid, n);
                    }
                    if (count <= 0) return reject(invalid, n);
                    branch.tests.add(new Test(n.id(), "time:" + unit, not ? "LT" : "GE", BigDecimal.valueOf(-count)));
                    return negate("s.time >= " + unit + "(-" + count + ") && s.time <= days(0)", not);
                }
                default -> {
                    try {
                        return comparison(n, not, branch);
                    } catch (ArithmeticException | NumberFormatException e) {
                        return reject(invalid, n);
                    }
                }
            }
        }

        String reject(Set<Integer> problems, Node n) {
            problems.add(n.id());
            return "";
        }

        String selection(Node n, boolean not, Branch branch) {
            boolean pool = n.op().equals("MOD_POOL");
            var options = List.of(n.value().split(",", -1));
            if (!n.field().equals("mod") || !n.children().isEmpty() || options.size() > 32
                    || !options.stream().allMatch(item -> Mods.valid(item, pool))) return reject(invalid, n);
            boolean nm = options.contains("NM");
            var single = options.stream().filter(Mods.ACTIVE::contains).toList();
            List<Set<String>> exact = new ArrayList<>();
            List<String> alternatives = new ArrayList<>();
            if (!single.isEmpty()) {
                String size = pool ? (nm ? "" : "size(s.mods) > 0 && ") : "size(s.mods) " + (nm ? "<=" : "==") + " 1 && ";
                alternatives.add(size + "s.mods.all(mod, mod.acronym in ['" + String.join("', '", single) + "'])");
            } else if (nm) alternatives.add("size(s.mods) == 0");
            for (String item : options) {
                if (item.length() <= 2) continue;
                Set<String> codes = new TreeSet<>();
                StringBuilder match = new StringBuilder("size(s.mods) == " + item.length() / 2);
                for (int i = 0; i < item.length(); i += 2) {
                    codes.add(item.substring(i, i + 2));
                    match.append(" && s.mods.exists(mod, mod.acronym == '").append(item, i, i + 2).append("')");
                }
                exact.add(codes);
                alternatives.add(match.toString());
            }
            Predicate<Set<String>> allowed = set -> set.isEmpty() ? nm :
                    ((pool || set.size() == 1) && single.containsAll(set)) || exact.contains(set);
            branch.mods.add(new ModTest(n.id(), not ? allowed.negate() : allowed));
            String result = String.join(" || ", alternatives);
            return negate(!not && alternatives.size() > 1 ? "(" + result + ")" : result, not);
        }

        String comparison(Node n, boolean not, Branch branch) {
            String field = n.field(), raw = n.value();
            String path = switch (field) {
                case "acc", "totalCombo", "miss", "pp", "score", "rank", "passed", "mode" -> "s." + field;
                case "cb" -> "s.maxCombo";
                case "fc" -> "s.fullCombo";
                case "lazer" -> "s.isLazer";
                case "star", "bpm", "ar", "od", "cs", "hp" -> "m." + field;
                case "length" -> "m.totalLength";
                case "n50", "n100", "n200", "n300", "n320" -> "s.count" + field.substring(1);
                default -> null;
            };
            if (path == null) return reject(unsupported, n);
            if (!OPS.containsKey(n.op())) return reject(invalid, n);
            boolean equality = n.op().equals("EQ") || n.op().equals("NE");
            BigDecimal value;
            String literal;
            switch (field) {
                case "rank", "mode" -> {
                    boolean rank = field.equals("rank");
                    if (!rank && !equality) return reject(invalid, n);
                    String name = rank ? raw.toUpperCase(Locale.ROOT) : raw;
                    if (name.equals("SS")) name = "X";
                    if (name.equals("SSH")) name = "XH";
                    int index = (rank ? RANKS : MODES).indexOf(name);
                    if (index < 0) return reject(invalid, n);
                    value = BigDecimal.valueOf(index);
                    literal = "'" + name + "'";
                }
                case "fc", "passed", "lazer" -> {
                    if (!equality || !(raw.equals("true") || raw.equals("false"))) return reject(invalid, n);
                    value = raw.equals("true") ? BigDecimal.ONE : BigDecimal.ZERO;
                    literal = raw;
                }
                case "acc", "pp", "star", "bpm", "ar", "od", "cs", "hp" -> {
                    boolean percent = field.equals("acc") && raw.endsWith("%");
                    value = decimal(percent ? raw.substring(0, raw.length() - 1) : raw);
                    if (field.equals("acc")) {
                        int cmp = value.compareTo(BigDecimal.ONE);
                        if (!percent && cmp == 0) return reject(ask, n);
                        if (percent || cmp > 0) value = value.movePointLeft(2);
                        if (value.compareTo(BigDecimal.ONE) > 0) return reject(invalid, n);
                    }
                    double d = value.doubleValue();
                    if (!Double.isFinite(d) || (d == 0 && value.signum() != 0)) return reject(invalid, n);
                    literal = value.stripTrailingZeros().toPlainString();
                    if (!literal.contains(".")) literal += ".0";
                }
                case "length" -> {
                    if (raw.endsWith("min")) {
                        value = decimal(raw.substring(0, raw.length() - 3)).multiply(BigDecimal.valueOf(60));
                    } else if (raw.endsWith("s")) {
                        value = decimal(raw.substring(0, raw.length() - 1));
                    } else return reject(raw.matches("[0-9]+(\\.[0-9]+)?") ? ask : invalid, n);
                    literal = Long.toString(value.longValueExact());
                }
                default -> {
                    if (!raw.matches("[0-9]+")) return reject(invalid, n);
                    value = new BigDecimal(raw);
                    literal = Long.toString(value.longValueExact());
                }
            }
            branch.tests.add(new Test(n.id(), field, not ? NEGATED.get(n.op()) : n.op(), value));
            String expr = negate(path + " " + OPS.get(n.op()) + " " + literal, not);
            return switch (field) {
                case "ar", "od", "cs", "hp" -> path + " != null && " + expr;
                default -> expr;
            };
        }
    }

    private record Test(int id, String field, String op, BigDecimal value) {
    }

    private record ModTest(int id, Predicate<Set<String>> matches) {
    }

    private static final class Branch {
        static final List<Set<String>> PROFILES     = profiles();
        final        List<Test>        tests        = new ArrayList<>();
        final        List<ModTest>     mods         = new ArrayList<>();
        final        List<Branch>      alternatives = new ArrayList<>();

        Branch alternative() {
            Branch child = new Branch();
            alternatives.add(child);
            return child;
        }

        // Inherit only enclosing conjunctions, never constraints from siblings of an OR.
        void check(List<Test> outer, List<ModTest> inherited, Set<Integer> conflicts) {
            List<Test> all = new ArrayList<>(outer);
            all.addAll(tests);
            for (List<Test> group : all.stream().collect(Collectors.groupingBy(Test::field)).values()) {
                if (group.size() > 1) checkRange(group, conflicts);
            }
            List<ModTest> constraints = new ArrayList<>(inherited);
            constraints.addAll(mods);
            if (constraints.size() > 1 && PROFILES.stream().noneMatch(set -> constraints.stream().allMatch(t -> t.matches.test(set)))) {
                for (ModTest t : constraints) conflicts.add(t.id);
            }
            for (Branch child : alternatives) child.check(all, constraints, conflicts);
        }
    }
}
