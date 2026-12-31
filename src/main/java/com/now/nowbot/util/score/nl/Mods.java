package com.now.nowbot.util.score.nl;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.now.nowbot.util.score.nl.Node.*;

final class Mods {
    static final         String      CODE              = "(?:nm|hd|hr|dt|nc|ht|ez)";
    static final         Set<String> ACTIVE            = Set.of("HD", "HR", "DT", "NC", "HT", "EZ");
    static final         Pattern     EXCLUDE           = Pattern.compile("排除|除外|剔[除掉]|去掉|过滤掉|不要|不看|不接受|不允许|不(?:能|得|准|使)?用|不收|不留|不含|禁[止用]|非(?!空)|别给我|别[算收用带开]|拒绝|不是|就算了");
    static final         Pattern     STRICT            = Pattern.compile("(?:mods?|模组)[:=]|(?:只允许|只准|仅允许|只能|只可|白名单|限用|仅限|限开|单开|只开|只许)(?!带|有|包含)");
    private static final Pattern     MOD               = Pattern.compile(CODE);
    private static final String      FRAME             = "[^a-z0-9#<>=!/+,-]*";
    private static final Pattern     ITEMS             = Pattern.compile(FRAME + "(" + CODE + "++(?:[/,+]" + CODE + "++)*)" + FRAME);
    private static final Pattern     ALIAS             = Pattern.compile("(?i)(?<![a-z])(?:hidden|hard\\s*rock|double\\s*time|nightcore|half\\s*time|easy|no\\s*mods?)(?![a-z])|夜核|稳定版|裸打");
    private static final Pattern     EMPTY             = Pattern.compile("(?:无|没(?:有|开过?|带|用|加)?|不带|不开|不加|不使用)(?:任何)?(?:mods?|模组)(?!限制)|(?:什么|一个|任何)(?:mods?|模组)[都也]没[开加带用]");
    private static final Pattern     JOINED            = Pattern.compile("(?<!不)(?:可以?|允许|能)一起[开用]|选一个或两个|组合|混[搭用]|叠加|搭配");
    private static final Pattern     UNRANKED          = Pattern.compile("不(?:能|会|可)?(?:计|算|给|加|获得|参与|支持|出|提供)|没有?|拿不到|unranked");
    private static final Pattern     POOL              = Pattern.compile("组合|混搭|混用|搭配|随便搭|叠加|多选|一起[用开]|一起使用|模组池|选一个或两个");
    private static final Pattern     SINGLE            = Pattern.compile("(?:不(?:可以?|能|要|许|准|允许)?|禁止)(?:组合|混[搭用]|搭配|叠加|一起[用开]|同时开)|单选|只开一个|(?<!至少)选一(?!个或)|其一");
    private static final Pattern     UNSUPPORTED_LIMIT = Pattern.compile("以外|之外|除了|(?:至少|至多|最多|最少|必须|只)(?:使用|选|开|有|带)?[两二三四五六七]|必须(?:叠加|组合|混搭|同时|一起)");

    static String aliases(String raw) {
        String text = ALIAS.matcher(raw).replaceAll(m -> switch (Classifier.clean(m.group())) {
            case "hidden" -> "HD";
            case "hardrock" -> "HR";
            case "doubletime" -> "DT";
            case "nightcore", "夜核" -> "NC";
            case "halftime" -> "HT";
            case "easy" -> "EZ";
            case "稳定版" -> "stable";
            default -> "NM";
        });
        String compact = Classifier.clean(text);
        if (!isPolicy(compact) && EMPTY.matcher(compact).find()) return EMPTY.matcher(compact).replaceAll("nm");
        return text;
    }

    static boolean isPolicy(String text) {
        return (text.contains("pp") || text.contains("表现分") || text.contains("ranked"))
                && (text.contains("mod") || text.contains("模组"));
    }

    static Node decode(int id, String text, String action) {
        if (text.contains("不限") || text.matches(".*没有(?:mods?|模组)限制.*"))
            return unknown(id, "mod", "AMBIGUOUS_COMPARISON");
        if (isPolicy(text)) return policy(id, text, action);
        text = text.replace('\u3001', ',');
        if (text.contains("nm/") || text.contains("/nm")) text = text.replaceAll(",?nm也(?:算|行|可以)$", "");
        if (text.contains(",")) text = text.replaceAll(",(?!" + CODE + ")", "");
        if (STRICT.matcher(text).find()) text = text.replaceAll("(?<=" + CODE + ")或(?:者)?(?=" + CODE + ")", "/");
        if (JOINED.matcher(text).find() || (SINGLE.matcher(text).find() && !text.contains("一起"))) {
            text = text.replaceAll("(?<=" + CODE + ")[和与或](?=" + CODE + ")", "/");
        }
        boolean explicit = text.contains("nm") || text.contains("/") || text.contains(",") || STRICT.matcher(text).find();
        if (explicit || (action.equals("MOD_POOL") && POOL.matcher(text).find() && !text.contains("一起")))
            return selection(id, text, action);
        return presence(id, text, action);
    }

    private static Node policy(int id, String text, String action) {
        String rest = text.replaceAll("mods?|pp|(?:un)?ranked", "");
        if (rest.matches(".*[a-z0-9<>=!/+].*")) return unknown(id, "_", "UNSUPPORTED_FIELD");
        if (!(action.equals("PP_MODS") || action.equals("NO_PP_MODS")))
            return unknown(id, "mod", "AMBIGUOUS_COMPARISON");
        var outer = EXCLUDE.matcher(text);
        boolean reject = outer.find();
        if (reject && outer.find()) return unknown(id, "mod", "AMBIGUOUS_NEGATION");
        boolean negative = reject != UNRANKED.matcher(outer.replaceAll("")).find();
        if (!reject && negative != action.equals("NO_PP_MODS") && text.matches(".*[不没无非].*")) {
            return unknown(id, "mod", "AMBIGUOUS_NEGATION");
        }
        Node policy = atom("PP_MODS", id, "mod", "");
        return negative ? not(policy) : policy;
    }

    private static Node presence(int id, String text, String action) {
        List<Node> mods = new ArrayList<>();
        Matcher m = MOD.matcher(text);
        while (m.find()) mods.add(atom("HAS_MOD", id, "mod", m.group().toUpperCase(Locale.ROOT)));
        if (mods.isEmpty() || m.replaceAll("").replaceAll("mods?", "").matches(".*[a-z0-9<>=].*"))
            return unknown(id, "_", "UNSUPPORTED_FIELD");
        if (action.equals("MOD_ONE_OF") || action.equals("MOD_POOL")) {
            if (EXCLUDE.matcher(text).find() || text.matches(".*[不没禁].*")) {
                action = mods.size() == 1 ? "NO_MOD" : "AMBIGUOUS_NEGATION";
            } else if (text.matches(".*(?:带|开|包含|使用|其他|别的|一起).*")) action = "HAS_MOD";
            else return unknown(id, "mod", "AMBIGUOUS_COMPARISON");
        }
        Node together = group("AND", mods);
        Node neither = group("AND", mods.stream().map(Node::not).toList());
        if (mods.size() > 1 && text.matches(".*(?:不(?:能|可|许|要)|别).*一起[开用].*")) return not(together);
        return switch (action) {
            case "HAS_MOD" -> together;
            case "NO_MOD" -> neither;
            case "NOT_ALL_MOD" -> not(together);
            case "AMBIGUOUS_NEGATION" -> mods.size() == 1 ? neither : choice(id, action, neither, not(together));
            default -> unknown(id, "mod", "AMBIGUOUS_NEGATION");
        };
    }

    private static Node selection(int id, String text, String action) {
        if (UNSUPPORTED_LIMIT.matcher(text).find()) return unknown(id, "mod", "AMBIGUOUS_COMPARISON");
        boolean single = SINGLE.matcher(text).find();
        boolean pool = !single && POOL.matcher(text).find();
        String source = text.replaceAll("(?:mods?|模组)(?:限制)?[:=]?", "");
        boolean negative = EXCLUDE.matcher(SINGLE.matcher(source).replaceAll("")).find() || source.contains("不算");
        Matcher list = ITEMS.matcher(source);
        if (!list.matches()) return unknown(id, "_", "UNSUPPORTED_FIELD");
        String target = list.group(1).toUpperCase(Locale.ROOT);
        if (target.equals("NM")) {
            Node empty = atom("MOD_ONE_OF", id, "mod", "NM");
            return negative ? not(empty) : empty;
        }
        if (negative || (target.contains("NM") && text.matches(".*(?:非空|至少[开选用带]?一).*")))
            return unknown(id, "mod", "AMBIGUOUS_NEGATION");
        if (!(action.equals("MOD_ONE_OF") || action.equals("MOD_POOL")) && !pool && !single && !STRICT.matcher(text).find()) {
            return unknown(id, "mod", "AMBIGUOUS_COMPARISON");
        }
        Set<String> options = new LinkedHashSet<>();
        for (String item : target.split(pool ? "[/,+]" : "[/,]")) {
            String option = item.replace("+", "");
            if (!valid(option, pool)) return unknown(id, "_", "UNSUPPORTED_FIELD");
            options.add(option);
        }
        return atom(pool ? "MOD_POOL" : "MOD_ONE_OF", id, "mod", String.join(",", options));
    }

    static boolean valid(String item, boolean pool) {
        if (item.equals("NM")) return true;
        if (item.isEmpty() || item.length() % 2 != 0 || item.length() > (pool ? 2 : 6)) return false;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < item.length(); i += 2) {
            String code = item.substring(i, i + 2);
            if (!ACTIVE.contains(code) || !seen.add(code)) return false;
        }
        return !(seen.contains("HR") && seen.contains("EZ")) && seen.stream().filter(Set.of("DT", "NC", "HT")::contains).count() <= 1;
    }
}
