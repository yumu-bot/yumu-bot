package com.now.nowbot.util.score.nl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class Segmenter {
    private static final Pattern MOD_END     = Pattern.compile("(?i)" + Mods.CODE + "\\s*$");
    private static final Pattern MOD_START   = Pattern.compile("(?i)\\s*" + Mods.CODE);
    private static final Pattern LIST        = Pattern.compile("(?i)mods?(?!e)|模组|[/\\u3001]|组合|混搭|搭配|叠加");
    private static final Pattern COMPARISON  = Pattern.compile("(?:等于|以上|以下|更高|更低|者以上|者以下)");
    private static final String  CLIENT      = "(?:(?:lz|lazer|stable)(?:客户端|端|版)?|稳定版)";
    private static final String  PP_RULE     = "(?:用过)?(?:所有)?不?(?:会|能|可以?)?(?:计[入算]?|算|参与)(?:pp|表现分)";
    private static final String  RESTRICTION = "(?:(?:仅限|只限|限|只看)?" + CLIENT + "|(?:无|没开|不带)?(?:mods?(?!e)|模组)|裸打|" + PP_RULE + "|(?:排除|去掉|别给我)" + Mods.CODE + ")";
    private static final Pattern END         = Pattern.compile("(?i)(?:[0-9%]|秒|分钟|个月|天|半年|年|以上|以下|过图|全连|失误|漏击|miss|fc|mania|osu|模式|组合|混搭|搭配|叠加|mods?|模组|裸打|" + CLIENT + "|" + Mods.CODE + ")$");
    private static final Pattern BRIDGE      = Pattern.compile("(?:打?的(?:成绩)?|成绩)?(?:(?<!以)[上里]的?)?(?:要求)?$");
    private static final Pattern EMPTY_END   = Pattern.compile("(?i)(?:无|没开|不带|no)(?:mods?|模组)$");
    private static final Pattern MOD_TAIL    = Pattern.compile("(?i)(?:(?:每局)?(?:可|可以|不能|禁止|不许|不可|不要|自由|允许|只能|只取|至少|最多|任意|可单开也可)(?:任意|自由)?(?:组合|叠加|混搭|搭配|单开|其中一个|开一[种个]|选一[种个])|(?:其他|别的)mods?随意|还能有别的mods?|不许(?:带|混)(?:别的|其他)(?:mods?)?|(?:裸打|nm)也(?:算|行|可以))");
    private static final Pattern START       = Pattern.compile("(?i)(?:acc|cb|pp|combo|ar|od|cs|hp|sr|bpm|miss|fc|rank|score|mania|osu|taiko|catch|n[0-9]+|无|零|不要|不能有|不能带|不带|只要|全连|过图|带|最近|准度|准确率|连击|星级|时长|评级|" + RESTRICTION + "|" + Mods.CODE + ")");
    private static final Pattern PERIOD      = Pattern.compile("(?:最近|过去|近)[的这]?(?:半年|[0-9一二两三四五六七八九十]+(?:天|日|个月|年))(?:以?内|之内|以来)?[里中]?(?:打出来的|打的|取得的|的)?$");
    private static final Pattern NEXT_ATOM   = Pattern.compile("(?i)(?:不要[有带]?|无|零|不能[有带]|不?带|只要)?(?:miss|漏击|失误|fc|全连|过图|(?:pp|acc|cb)(?=\\s*[<>=!])|" + RESTRICTION + "|" + Mods.CODE + ")");
    private final        Pattern separators;

    Segmenter(String[] words) {
        String alternatives = Arrays.stream(words).sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).collect(Collectors.joining("|"));
        separators = Pattern.compile("(?i)[,;\\u3001\\u3002()]|!(?!=)|\\+(?=\\s*(?:" + RESTRICTION + "))|(?:不要|并非|非|不是|排除|不满足|不|只看|只要|只留|筛选|满足)(?=\\s*\\()|(?<=\\))(?:的成绩|的)$|" + alternatives);
    }

    static String scan(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            out.append(c >= '\uff01' && c <= '\uff5e' ? (char) (c - 0xfee0) : c);
        }
        return out.toString();
    }

    private static boolean asciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    List<String> split(String raw) {
        if (raw.isBlank() || raw.length() > 512) throw new IllegalArgumentException("Expected 1..512 UTF-16 units");
        String text = scan(raw);
        var sep = separators.matcher(text).useTransparentBounds(true);
        List<String> parts = new ArrayList<>();
        int start = -1, end = 0;
        char quote = 0;
        for (int i = 0; i < text.length(); ) {
            char c = text.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                i++;
                continue;
            }
            if (c == '"' || c == '\'' || c == '\u201c' || c == '\u2018') {
                quote = c == '\u201c' ? '\u201d' : c == '\u2018' ? '\u2019' : c;
                if (start < 0) start = i;
                i++;
                continue;
            }
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            boolean cut = sep.region(i, text.length()).lookingAt() &&
                    !insideAtom(text, start, i, sep.end(), sep.group());
            boolean adjacent = false;
            if (!cut && start >= 0 && START.matcher(text).region(i, text.length()).lookingAt()) {
                String prev = BRIDGE.matcher(text.substring(start, i).stripTrailing()).replaceFirst("");
                boolean spaced = Character.isWhitespace(text.charAt(i - 1));
                boolean list = LIST.matcher(prev).find();
                boolean complete = Atoms.EXPLICIT_FIELD.matcher(prev).find() || prev.matches(".*[0-9星%](?:以上|以下)")
                        || prev.endsWith("裸打") || prev.endsWith("稳定版") || prev.endsWith("模式") || prev.endsWith("端")
                        || (list && (MOD_END.matcher(prev).find() || prev.endsWith("组合"))) || EMPTY_END.matcher(prev).find();
                adjacent = PERIOD.matcher(prev).find() || (END.matcher(prev).find() &&
                        ((spaced && (complete || MOD_END.matcher(prev).find())) ||
                                (complete && NEXT_ATOM.matcher(text).region(i, text.length()).lookingAt())));
                if (adjacent && list && MOD_END.matcher(prev).find() && MOD_START.matcher(text).region(i, text.length()).lookingAt())
                    adjacent = false;
            }
            if ((cut || adjacent) && start >= 0) {
                parts.add(raw.substring(end, start));
                String atom = raw.substring(start, i).stripTrailing();
                parts.add(atom);
                end = start + atom.length();
                start = -1;
            }
            if (cut) i = sep.end();
            else {
                if (start < 0) start = i;
                i++;
            }
        }
        if (quote != 0) throw new IllegalArgumentException("Unclosed quote");
        if (start != -1) {
            parts.add(raw.substring(end, start));
            String atom = raw.substring(start).stripTrailing();
            parts.add(atom);
            end = start + atom.length();
        }
        parts.add(raw.substring(end));
        if (parts.size() == 1) throw new IllegalArgumentException("Missing condition");
        return List.copyOf(parts);
    }

    private boolean insideAtom(String text, int start, int i, int after, String sep) {
        if (sep.equals("或") && COMPARISON.matcher(text).region(after, text.length()).lookingAt()) return true;
        if ((sep.equals(",") || sep.equals("\u3001") || sep.equals("或") || sep.equals("或者")) && start >= 0) {
            String prev = Classifier.clean(Mods.aliases(text.substring(start, i)));
            String tail = Classifier.clean(text.substring(after));
            if (MOD_END.matcher(prev).find() && MOD_START.matcher(text).region(after, text.length()).lookingAt()) {
                if (Mods.STRICT.matcher(prev).find()) return true;
                if (sep.startsWith("或")) return false;
                return LIST.matcher(prev).find() || tail.matches("[a-z,\\u3001/+]+的?(?:任意|自由)?(?:组合|混搭|搭配|叠加).*");
            }
            if (sep.startsWith("或") && !prev.endsWith("选一个")) return false;
            String next = tail.split("[,;]", 2)[0];
            if (prev.matches(".*" + Mods.CODE + ".*") && MOD_TAIL.matcher(next).matches()) return true;
            if (prev.matches(".*(?:mods?|模组)都(?:行|可以)") && next.matches("能?(?:计入|算进?)(?:pp|表现分)(?:就行|即可)?"))
                return true;
        }
        if (sep.equals("与") && i > 0 && text.charAt(i - 1) == '参') return true;
        if (start >= 0 && sep.equals("二选一") && text.substring(start, i).contains("/")) return true;
        if (start >= 0 && sep.equals("或") && text.substring(start, i).endsWith("选一个") && text.startsWith("两个", after))
            return true;
        if (start >= 0 && (sep.equals("还得") || sep.equals("也得") || sep.equals("也要") || sep.equals("还要"))
                && Classifier.clean(text.substring(start, i)).matches("(?:mods?|模组)")) return true;
        if ((sep.equals("全部") || sep.equals("都")) && (start < 0 || !END.matcher(text.substring(start, i)).find())
                && Mods.isPolicy(Classifier.clean(text.substring(after)))) return true;
        if (sep.equals("再") && after < text.length() && "高低长短多少快慢".indexOf(text.charAt(after)) >= 0)
            return true;
        if (sep.equals("要不") && i > 0 && "只不我".indexOf(text.charAt(i - 1)) >= 0) return true;
        if (sep.equals("都") && (text.startsWith("行", after) || text.startsWith("可以", after))) return true;
        if (sep.equals("!") && i > 2 && text.regionMatches(true, i - 3, "osu", 0, 3)) return true;
        if (sep.equalsIgnoreCase("and") || sep.equalsIgnoreCase("or")) {
            if ((i > 0 && asciiLetter(text.charAt(i - 1))) || (after < text.length() && asciiLetter(text.charAt(after))))
                return true;
        }
        if (sep.equals("和") || sep.equals("与")) {
            if (text.substring(i + 1).contains("分差")) return true;
            return MOD_END.matcher(text.substring(0, i)).find() && MOD_START.matcher(text).region(after, text.length()).lookingAt();
        }
        if (sep.startsWith("同时") && (start == -1 || text.substring(start, i).matches(".*(?:要|不能|排除|别|必须|不许)")
                || (text.startsWith("开", after) && MOD_END.matcher(text.substring(start, i)).find()))) return true;
        if (start < 0) return false;
        if (sep.startsWith("都") || sep.equals("全都") || sep.equals("均")) {
            String prev = text.substring(start, i);
            if (prev.matches("(?i).*(?:mods?|模组)") && Classifier.clean(text.substring(after)).matches("(?:要|必须)?" + PP_RULE + ".*"))
                return true;
            if (LIST.matcher(prev).find() && text.substring(after).matches("(?:看看|要|不要|收|可以|行|没开|没用|没带|别算|不算)?(?:[,;)].*)?"))
                return true;
            return !END.matcher(prev.stripTrailing()).find() || MOD_END.matcher(prev).find()
                    || prev.contains("一个") || prev.contains("一次") || text.startsWith("不到", after);
        }
        return sep.equals("最后") && text.startsWith("一次", after);
    }
}
