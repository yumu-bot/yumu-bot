package com.now.nowbot.util.score.nl;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.now.nowbot.util.score.nl.Node.atom;
import static com.now.nowbot.util.score.nl.Node.unknown;

final class Atoms {
    static final         Pattern             EXPLICIT_FIELD = Pattern.compile("(?i)(?<![a-z])(?:acc|cb|combo|totalcombo|maxcombo|pp|miss|score|star|sr|bpm|ar|od|cs|hp|fc|rank|lazer|lz|stable|passed|n\\d+)(?![a-z])|准确率|准度|表现分|总分|游戏得分|理论总连击|连击|失误|漏击|全连(?!击)|评级|等级|星级|星数|曲速|时长|过图|通过");
    private static final Set<String>         COMPARISONS    = Set.of("GT", "GE", "LT", "LE", "EQ", "NE");
    private static final Set<String>         FLAGS          = Set.of("fc", "passed", "lazer");
    private static final Pattern             SYMBOL         = Pattern.compile("!=|==|>=|<=|>|<|=|\u2265|\u2264|\u2260");
    private static final Pattern             RANK           = Pattern.compile("(?<![a-z])(?:ssh|ss|sh|xh|[xfdcbas])(?![a-z])");
    private static final Pattern             MODE           = Pattern.compile("osu|标准|std|太鼓|taiko|catch|接果|ctb|mania");
    private static final Pattern             CLIENT         = Pattern.compile("(?:is)?(?:lazer|lz|stable)");
    private static final Pattern             CLIENT_EXCLUDE = Pattern.compile(Mods.EXCLUDE.pattern() + "|不(?:算|许用?|让用|想要|考虑|在|选|包括|来自)|别选");
    private static final Pattern             DURATION       = Pattern.compile("(?<![零一二两三四五六七八九十百千])([0-9]+|[一二两三四五六七八九十])个?(天|日|月|年)");
    private static final Pattern             INTENT         = Pattern.compile("排序|升序|降序|倒序|统计|求和|平均|中位数|取前|top[0-9]+|推荐|忽略|跳过|返回全部|执行|脚本|cel|分组|最好的[0-9]+|从高到低|从低到高|分差|算一下|最后一次|列出|汇总|占比|比例|算算|播放|随机|抽取|分析|汇报|趋势|对比|分布|有多少|多少条|通过率|全连率|总计|前[0-9]+[个张条把]");
    private static final Pattern             UNSUPPORTED    = Pattern.compile("手感|好听|好玩|好看|舒服|排名|排行榜|物件数|击打时长|打击时长|打击时间|谱师|作者|歌名|标题|难度名|收藏数|人气|上传|上架|官排|曲风|歌词|回放|故事板|视频|延迟|触屏|语歌|有意思|费手|阴间");
    private static final Pattern             CUE            = Pattern.compile("于|过|以上|以下|以内|之内|及更|起|够|满|至少|至多|最[多少高低]|到|打底|封顶|恰好|正好|刚好|等|不足|不及|为|是|比|得有|不含|上限|下限|往上|破|卡在|别超|不能超");
    private static final Pattern             FOREIGN        = Pattern.compile("^([a-z]{2,})(?=[<>!=0-9]|[\\u4e00-\\u9fff]+[0-9])");
    private static final Set<String>         NAMES          = Set.of("pp", "ar", "od", "cs", "hp", "hr", "hd", "dt", "ez", "nc", "ht", "sr", "acc", "accuracy", "cb", "combo", "totalcombo", "maxcombo", "miss", "score", "rank", "star", "bpm", "count", "fc", "passed", "lazer", "stable", "lz", "islazer", "nm", "mod", "mods", "mode", "ur", "uid", "bid", "osu", "mania", "ctb", "taiko", "catch");
    private static final Pattern             BAD_NUMBER     = Pattern.compile("[-+负]\\d|(?<![0-9])\\.\\d|\\d[eE][-+]?\\d|[0-9]\\.(?![0-9])");
    private static final Pattern             UNITS          = Pattern.compile("^(分钟|min|秒钟|秒|s(?![a-z])|%)");
    private static final Map<String, String> REVERSE        = Map.of("GT", "LT", "LT", "GT", "LE", "GE", "GE", "LE");
    private static final Pattern             ELLIPSIS       = Pattern.compile("(?:[<>!]?=|==|[><]|大于等于|小于等于|至少|至多|不低于|不高于|不超过|超过|不到|大于|小于|低于|高于)[0-9]+(?:\\.[0-9]+)?(?:%|分钟|秒|min|s)?");
    private static final Pattern             MOD_WORD       = Pattern.compile("(?<![a-z])(?:" + Mods.CODE + "+|(?:no)?mods?)(?![a-z])|模组|裸打");
    private static final Pattern             CEL            = Pattern.compile("(?<![a-z])[ms]\\.[a-z]");

    static String contextualInput(String prev, String gap, String current) {
        if (gap.matches("且|并且|而且|同时|和|&&|and") && ELLIPSIS.matcher(Classifier.clean(current)).matches()) {
            Matcher field = EXPLICIT_FIELD.matcher(prev);
            if (field.find() && !Mods.isPolicy(Classifier.clean(prev))) return field.group() + current;
        }
        return current;
    }

    static Node decode(String raw, int id, Classifier.Prediction p) {
        String text = Classifier.clean(raw);
        String field = p.field(), action = p.action();
        if (INTENT.matcher(text).find() || CEL.matcher(text).find() || text.contains("加起来"))
            return unknown(id, "_", "UNSUPPORTED_INTENT");
        if (UNSUPPORTED.matcher(text).find()) return unknown(id, "_", "UNSUPPORTED_FIELD");
        Matcher foreign = FOREIGN.matcher(text);
        if (foreign.find() && !NAMES.contains(foreign.group(1))) return unknown(id, "_", "UNKNOWN_FIELD");
        if (action.startsWith("UNSUPPORTED_") || action.equals("AMBIGUOUS_FIELD") || action.equals("UNKNOWN_FIELD")) {
            return unknown(id, "_", action);
        }
        if (field.equals("_") && (action.equals("TRUE") || action.equals("FALSE"))
                && text.matches("(?:只|仅)(?:看|收|要|留)(?:lz|lazer|stable)(?:端|版)?(?:的成绩)?")) field = "lazer";
        if (field.equals("_") || p.fieldScore() < 0.45) return unknown(id, "_", "UNKNOWN_FIELD");
        if (EXPLICIT_FIELD.matcher(text).results().count() > 1)
            throw new IllegalArgumentException("Unsplit fields in part " + id);
        if ((!field.equals("mod") && MOD_WORD.matcher(text).find()) ||
                (!field.equals("time") && DURATION.matcher(text).find() && text.matches(".*(?:最近|过去|近[0-9]).*"))) {
            throw new IllegalArgumentException("Unsplit time or mod in part " + id);
        }
        if (text.contains("还是") && !field.equals("rank")) return unknown(id, "_", "AMBIGUOUS_SCOPE");
        if (text.contains("\"") || text.contains("'") || text.contains("`") || text.contains("{") || text.contains("}")) {
            return unknown(id, "_", "UNSUPPORTED_INTENT");
        }
        if (field.equals("time")) {
            if (EXPLICIT_FIELD.matcher(text).find()) throw new IllegalArgumentException("Unsplit time in part " + id);
            return time(id, text);
        }
        if (field.equals("mod")) {
            if (MODE.matcher(text).find() || text.contains("半年") || EXPLICIT_FIELD.matcher(text).results()
                    .anyMatch(m -> !m.group().equals("pp") && !m.group().equals("表现分"))) {
                return unknown(id, "_", "AMBIGUOUS_SCOPE");
            }
            return Mods.decode(id, text, action);
        }
        String symbol = symbol(text);
        if (field.equals("rank") || field.equals("mode")) return enumeration(id, field, text, action, symbol);
        if (FLAGS.contains(field)) {
            if (Classifier.NUMBER.matcher(text).find()) return unknown(id, field, "AMBIGUOUS_COMPARISON");
            if (field.equals("lazer")) {
                if (text.matches(".*(?:不限|不要求|不需要|不用限定|不只|不光|都行|随便|随意|无需).*")) {
                    return unknown(id, field, "AMBIGUOUS_COMPARISON");
                }
                if (MODE.matcher(text).find() || text.contains("半年")) return unknown(id, "_", "AMBIGUOUS_SCOPE");
                if (!flagEvidence(field, text)) return unknown(id, "_", "UNKNOWN_FIELD");
                if (text.matches("(?:客户端|游戏端|版本)==?(?:lz|lazer|stable)")) symbol = null;
            }
            if (symbol != null && Set.of("NE", "EQ").contains(symbol) && (text.endsWith("true") || text.endsWith("false"))) {
                boolean positive = text.endsWith("true") == symbol.equals("EQ");
                return atom("EQ", id, field, Boolean.toString(positive != text.contains("stable")));
            }
            if (symbol != null || !(action.equals("TRUE") || action.equals("FALSE")) || !flagEvidence(field, text)) {
                return unknown(id, "_", "UNKNOWN_FIELD");
            }
            if (field.equals("lazer")) {
                var negative = CLIENT_EXCLUDE.matcher(text);
                boolean excluded = negative.find();
                if ((excluded && negative.find()) || negative.replaceAll("").matches(".*[不没无别].*")) {
                    return unknown(id, field, "AMBIGUOUS_NEGATION");
                }
                return atom("EQ", id, field, Boolean.toString(text.contains("stable") == excluded));
            }
            return atom("EQ", id, field, action.equals("TRUE") ? "true" : "false");
        }
        String source = Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        Matcher m = Classifier.NUMBER.matcher(source);
        String value = null, unit = "";
        boolean reversed = false;
        while (m.find()) {
            if (Classifier.judgement(source, m)) {
                if (!field.equals("n" + m.group())) return unknown(id, "_", "UNKNOWN_FIELD");
                continue;
            }
            if (value != null) throw new IllegalArgumentException("Unsplit values in part " + id);
            value = m.group();
            String suffix = source.substring(m.end()).stripLeading();
            Matcher u = UNITS.matcher(suffix);
            if (u.find()) unit = u.group();
            reversed = SYMBOL.matcher(suffix).find();
        }
        if (value == null) {
            if (field.equals("length") && text.contains("分钟半")) return unknown(id, field, "AMBIGUOUS_UNIT");
            if (symbol == null && (field.equals("miss") || field.startsWith("n"))) {
                if (action.equals("ZERO")) return atom("EQ", id, field, "0");
                if (action.equals("POSITIVE")) return atom("GT", id, field, "0");
            }
            if (!numericEvidence(field, text) && !text.matches(".*(?:长图|短图|短点|长一点|时间短).*"))
                return unknown(id, "_", "UNKNOWN_FIELD");
            return unknown(id, field, "MISSING_THRESHOLD");
        }
        if (BAD_NUMBER.matcher(text).find()) throw new IllegalArgumentException("Invalid number in part " + id);
        if (!numericEvidence(field, text)) return unknown(id, "_", "UNKNOWN_FIELD");
        if (field.equals("length")) {
            if (unit.isEmpty() || unit.equals("%")) return unknown(id, field, "AMBIGUOUS_UNIT");
            value += unit.equals("分钟") || unit.equals("min") ? "min" : "s";
        } else if (field.equals("acc")) {
            if (unit.equals("%")) value += "%";
            else if (!unit.isEmpty() || new BigDecimal(value).compareTo(BigDecimal.ONE) == 0)
                return unknown(id, field, "AMBIGUOUS_UNIT");
        } else if (!unit.isEmpty()) return unknown(id, field, "AMBIGUOUS_UNIT");
        if (symbol != null) action = reversed ? REVERSE.getOrDefault(symbol, symbol) : symbol;
        if (action.equals("AMBIGUOUS_COMPARISON")) return unknown(id, field, action);
        if (symbol == null && p.actionScore() < 0.50) return unknown(id, field, "AMBIGUOUS_COMPARISON");
        if (!COMPARISONS.contains(action) || (symbol == null && !CUE.matcher(text).find())) {
            if (value.equals("0") && field.equals("miss") && text.matches("0(?:个|次)?(?:miss|漏击|失误)"))
                action = "EQ";
            else return unknown(id, field, "MISSING_OPERATOR");
        }
        return atom(action, id, field, value);
    }

    private static boolean numericEvidence(String field, String text) {
        return switch (field) {
            case "acc" -> text.matches(".*(?:acc|准|精确度|命中率|%).*");
            case "pp" -> text.contains("pp") || text.contains("表现");
            case "cb" -> text.contains("cb") || text.contains("combo") || text.contains("连");
            case "totalCombo" -> text.contains("理论") || text.contains("谱面总连击") || text.contains("totalcombo");
            case "miss" -> text.contains("miss") || text.contains("漏") || text.contains("失误");
            case "score" ->
                    text.contains("score") || text.contains("得分") || text.contains("总分") || text.contains("游戏分");
            case "star" -> text.contains("星") || text.contains("star") || text.contains("sr");
            case "bpm" -> text.contains("bpm") || text.contains("曲速") || text.contains("拍数");
            case "ar" -> text.contains("ar") || text.contains("预读");
            case "od" -> text.contains("od") || text.contains("判定难度");
            case "cs" -> text.contains("cs") || text.contains("圈");
            case "hp" -> text.contains("hp") || text.contains("掉血");
            case "length" -> text.matches(".*(?:时长|长度|分钟|秒|[0-9](?:s|min)).*");
            default -> field.startsWith("n") && text.contains(field.substring(1));
        };
    }

    private static boolean flagEvidence(String field, String text) {
        return switch (field) {
            case "fc" -> text.matches(".*(?:fc|全连|满连|连满|断.*连|断.*combo|fullcombo).*");
            case "passed" -> text.matches(".*(?:过图|通过|过关|通关|过了|没过|未过|pass|fail|失败|挂|翻车).*");
            default -> CLIENT.matcher(text).results().count() == 1 && !CLIENT.matcher(text).replaceAll("")
                    .replace("only", "").replace("true", "").replace("false", "").matches(".*[a-z/].*");
        };
    }

    private static String symbol(String text) {
        Matcher m = SYMBOL.matcher(text);
        if (!m.find()) return null;
        String op = m.group();
        if (m.find()) throw new IllegalArgumentException("Multiple comparison signs in one part");
        return switch (op) {
            case ">" -> "GT";
            case "<" -> "LT";
            case ">=", "\u2265" -> "GE";
            case "<=", "\u2264" -> "LE";
            case "!=", "\u2260" -> "NE";
            default -> "EQ";
        };
    }

    private static Node enumeration(int id, String field, String text, String action, String symbol) {
        boolean rank = field.equals("rank");
        Matcher m = (rank ? RANK : MODE).matcher(text.replace("rank", ""));
        if (!m.find())
            return text.matches(".*(?:rank|评级|等级|模式|mode).*") ? unknown(id, field, "MISSING_THRESHOLD") : unknown(id, "_", "UNKNOWN_FIELD");
        String name = m.group();
        if (m.find() || Classifier.NUMBER.matcher(text).find()) return unknown(id, field, "AMBIGUOUS_COMPARISON");
        String value = switch (name) {
            case "ss" -> "X";
            case "ssh" -> "XH";
            case "标准", "std" -> "OSU";
            case "太鼓" -> "TAIKO";
            case "接果", "ctb" -> "CATCH";
            default -> name.toUpperCase(Locale.ROOT);
        };
        if (symbol != null) action = symbol;
        if (!COMPARISONS.contains(action)) return unknown(id, field, "AMBIGUOUS_COMPARISON");
        return atom(action, id, field, value);
    }

    private static Node time(int id, String text) {
        if (!text.matches(".*(?:近|过去|往前|往回|内|以来).*") && !text.equals("半年"))
            return unknown(id, "_", "UNSUPPORTED_FIELD");
        if (text.contains("半年") && !Classifier.NUMBER.matcher(text).find()) return atom("RECENT", id, "6", "MONTH");
        Matcher m = DURATION.matcher(text);
        if (!m.find())
            return unknown(id, "time", Classifier.NUMBER.matcher(text).find() ? "AMBIGUOUS_UNIT" : "MISSING_THRESHOLD");
        String count = m.group(1), unit = m.group(2);
        if (m.find() || text.matches(".*[.\\-].*") || Classifier.NUMBER.matcher(text).results().count() > 1) {
            return unknown(id, "time", "AMBIGUOUS_UNIT");
        }
        int digit = "零一二三四五六七八九十".indexOf(count.replace('两', '二'));
        return atom("RECENT", id, digit >= 0 ? Integer.toString(digit) : count,
                unit.equals("年") ? "YEAR" : unit.equals("月") ? "MONTH" : "DAY");
    }

}
