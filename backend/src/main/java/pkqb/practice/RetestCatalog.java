package pkqb.practice;

import java.util.List;
import java.util.Set;

import static pkqb.practice.ReviewNotebook.Reason;

/** 供延迟复测使用的独立题集。题干、答案和推导一同维护，客户端选题前看不到内容。 */
final class RetestCatalog {
    /** 每个场景只属于一个明确标注的知识点，编号只用于回归和定位。 */
    private RetestCatalog() { }

    /**
     * 经公式核对的单选题。题集中的知识点、错因和提示不参与自动判分。
     * @param code 固定场景编号，用于校验题集变更
     * @param topic 原题明确标注的知识点
     * @param focus 优先匹配学生自己选择的错因，取值见 ReviewNotebook.Reason
     * @param text 新题的完整题干
     * @param options A 至 D 排列的选项
     * @param answer 唯一正确的选项字母
     * @param explanation 计算过程及结论
     * @param hints 依次提供的两步提示，不直接展示结论
     */
    record Card(String code, String topic, Reason focus, String text, List<String> options, String answer,
                String explanation, List<String> hints) { }

    /** 新题独立于体验卷、导入题和模型候选，修改题目时需同步维护逐题验算用例。 */
    static final List<Card> CARDS = List.of(
            new Card("library", "条件概率", Reason.CONDITION,
                    "图书馆今天借出 60 本书，其中 24 本是小说，小说中有 9 本是译作。从借出的小说中等可能抽 1 本，抽到译作的概率是多少？",
                    List.of("3/20", "3/8", "2/5", "5/8"), "B",
                    "只能从 24 本小说中抽，译作有 9 本。9/24 约分得 3/8。",
                    List.of("注意最后一句限定的书籍类别。", "先确定有资格被抽到的书，再数其中的译作。")),
            new Card("transfer", "条件概率", Reason.CONCEPT,
                    "某站所有旅客中，40% 需要换乘，14% 既需要换乘又携带行李。从需要换乘的旅客中等可能选 1 人，携带行李的概率是多少？",
                    List.of("14%", "26%", "35%", "54%"), "C",
                    "在换乘这一条件下，计算交集占条件事件的比例。14% ÷ 40% = 35%。",
                    List.of("先写出已经确定发生的事件。", "把交集的概率除以已知事件的概率。")),
            new Card("orchard", "条件概率", Reason.CALCULATION,
                    "果园抽检 80 箱水果，45 箱为苹果，其中 18 箱为一级品。等可能抽取一箱，已知是苹果，它是一级品的概率是多少？",
                    List.of("2/5", "9/40", "3/5", "9/16"), "A",
                    "以 45 箱苹果为分母，18 箱一级苹果为分子。18/45 同除以 9，得到 2/5。",
                    List.of("把已知类别作为新的总体。", "列出分数后，试试用分子与分母的最大公因数约分。")),
            new Card("two-days", "事件独立性", Reason.CONDITION,
                    "两天的抽奖结果相互独立。第一天中奖概率为 0.2，第二天为 0.4。已知第一天没中奖，第二天中奖的概率是多少？",
                    List.of("0.08", "0.2", "0.32", "0.4"), "D",
                    "两天结果独立，得知第一天没中奖不会改变第二天的中奖概率，仍为 0.4。",
                    List.of("看题目问的是两天同时发生还是某天的结果。", "独立事件的补事件也不影响另一个事件的概率。")),
            new Card("two-sensors", "事件独立性", Reason.CONCEPT,
                    "两个独立传感器在一次测试中发出信号的概率分别为 0.7 和 0.6。两者都发出信号的概率是多少？",
                    List.of("0.1", "0.42", "0.6", "0.88"), "B",
                    "独立事件同时发生的概率等于两个概率的乘积。0.7 × 0.6 = 0.42。",
                    List.of("“都发出”对应两个事件的交集。", "利用相互独立这一条件写出交集概率。")),
            new Card("two-lamps", "事件独立性", Reason.CALCULATION,
                    "甲、乙两盏灯能否点亮相互独立，点亮概率分别为 0.8 和 0.9。两盏灯都未点亮的概率是多少？",
                    List.of("0.72", "0.28", "0.02", "0.1"), "C",
                    "两盏灯未点亮的概率分别为 0.2 与 0.1，两者独立，所以 0.2 × 0.1 = 0.02。",
                    List.of("先将点亮概率分别换成未点亮的概率。", "两次失败需要同时发生，检查小数点的位置。")),
            new Card("cards", "不放回抽样", Reason.CONDITION,
                    "盒中有 6 张绿卡和 4 张白卡。第一张抽到白卡且未放回，第二张从剩余卡片中等可能抽取，抽到绿卡的概率是多少？",
                    List.of("2/3", "3/5", "5/9", "1/3"), "A",
                    "取走的是白卡，仍有 6 张绿卡，剩余 9 张卡。6/9 = 2/3。",
                    List.of("第一张卡和第二张要找的卡颜色相同吗？", "只有被取走的那一类减少，总数也要更新。")),
            new Card("tickets", "不放回抽样", Reason.CONCEPT,
                    "一叠 15 张奖券中有 5 张中奖券。随机抽走两张，已知其中恰有一张中奖。再从余下奖券中等可能抽 1 张，中奖的概率是多少？",
                    List.of("1/3", "5/13", "3/13", "4/13"), "D",
                    "去掉两张奖券后共有 13 张，其中中奖券还剩 5 − 1 = 4 张，概率为 4/13。",
                    List.of("已知前两张的中奖数量，无须枚举它们的次序。", "分别更新中奖券数与剩余奖券总数。")),
            new Card("marbles", "不放回抽样", Reason.CALCULATION,
                    "罐中有 8 颗黑珠和 5 颗白珠。先拿出 1 颗黑珠与 2 颗白珠，不放回。再等可能取 1 颗，取到白珠的概率是多少？",
                    List.of("5/13", "3/10", "4/10", "7/10"), "B",
                    "剩余白珠 5 − 2 = 3 颗，总数 13 − 3 = 10 颗，概率为 3/10。",
                    List.of("把黑珠和白珠剩余的颗数分开写。", "两种颜色的剩余颗数相加，核对是否等于原总数减去三颗。"))
    );

    /** 只针对明确标注的知识点查找，不根据标题或单次误选推断错因。 */
    static List<Card> candidates(String topic) {
        return CARDS.stream().filter(card -> card.topic().equals(topic)).toList();
    }

    /** 已经在练习或收藏中出现的题干不再作为新题，有多个候选时优先匹配自己标记的错因。 */
    static Card choose(List<Card> candidates, Reason reason, Set<String> seen) {
        Card fallback = null;
        for (Card card : candidates) {
            if (seen.contains(PaperVersions.stemKey(card.text()))) continue;
            if (card.focus() == reason) return card;
            if (fallback == null) fallback = card;
        }
        return fallback;
    }
}
