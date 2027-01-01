package eu.pulzargames.keyboard;

public final class PinyinChecks {
    private static int checked;

    private static void require(boolean passed, String reason) {
        if (!passed) throw new AssertionError(reason);
        checked++;
    }

    private static void pair(String syllable, String hans, String hant) {
        for (boolean traditional : new boolean[]{false, true}) {
            String result = Pinyin.candidates(syllable, traditional);
            String wanted = traditional ? hant : hans;
            String excluded = traditional ? hans : hant;
            require(result.contains(wanted), syllable + " missing " + wanted);
            require(result.codePoints().distinct().count() == result.codePointCount(0, result.length()),
                    syllable + " duplicate");
            if (!excluded.equals(wanted))
                require(!result.contains(excluded), syllable + " includes " + excluded);
        }
    }

    public static void main(String[] args) {
        pair("han", "汉", "漢");
        pair("guo", "国", "國");
        pair("shu", "书", "書");
        pair("ai", "爱", "愛");
        pair("xue", "学", "學");
        pair("che", "车", "車");
        pair("jian", "简", "簡");
        pair("lv", "绿", "綠");
        pair("wan", "湾", "灣");
        pair("ma", "吗", "嗎");
        pair("le", "乐", "樂");
        pair("yue", "乐", "樂");
        pair("xing", "行", "行");
        pair("hang", "行", "行");
        pair("nv", "女", "女");
        pair("lve", "略", "略");
        for (boolean traditional : new boolean[]{false, true}) {
            for (String invalid : new String[]{null, "", " ", "xx", "ni3", "nihao", "你", "x".repeat(5000)})
                require(Pinyin.candidates(invalid, traditional).isEmpty(), "Invalid input " + invalid);
            StringBuilder phrase = new StringBuilder();
            for (String input : new String[]{"Ni", "hao", "wo", "ai", "zhong", "guo"}) {
                String candidates = Pinyin.candidates(input, traditional);
                phrase.appendCodePoint(candidates.codePointAt(0));
            }
            require(phrase.toString().equals(traditional ? "你好我愛中國" : "你好我爱中国"),
                    "Unexpected first candidates " + phrase);
            for (String[] aliases : new String[][]{{"nü", "nv"}, {"LÜ", "lv"}, {"nue", "nve"},
                    {"lue", "lve"}, {"xve", "xue"}, {"jv", "ju"}, {"qv", "qu"}, {"yv", "yu"}}) {
                String candidates = Pinyin.candidates(aliases[0], traditional);
                require(!candidates.isEmpty() && candidates.equals(Pinyin.candidates(aliases[1], traditional)),
                        "Input alias " + aliases[0]);
            }
        }
        // Some simplified repertoire members are supplementary Unicode characters.
        require(Pinyin.candidates("ji", false).codePoints().anyMatch(Character::isSupplementaryCodePoint),
                "Missing supplementary Han characters");
        System.out.println("PASS: " + checked + " Mandarin candidate checks");
    }
}
