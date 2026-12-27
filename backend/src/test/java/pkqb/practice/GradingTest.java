package pkqb.practice;

import org.junit.jupiter.api.Test;
import pkqb.enums.RubricQuestionTypeEnum;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static pkqb.practice.Grading.Verdict.*;

/** 不依赖 AI 服务，验证等价答案、歧义输入、显式误差与逐空规则。 */
class GradingTest {
    /** 使用计算题判分，便于覆盖不同书写形式的数学结果。 */
    private Grading.Verdict number(String key, String input) {
        return Grading.evaluate(RubricQuestionTypeEnum.CALCULATION.getCode(), key, List.of(), List.of(), input).verdict();
    }

    /** 普通小数、分数、百分数与单位换算都采用精确比较。 */
    @Test
    void handlesNumericEquivalenceAndExplicitTolerance() {
        assertEquals(CORRECT, number("0.5", "1/2"));
        assertEquals(CORRECT, number("3/6", "50%"));
        assertEquals(CORRECT, number("-1/3", "2 / -6"));
        assertEquals(CORRECT, number("2.5 米", "250cm"));
        assertEquals(CORRECT, number("1min", "60 秒"));
        assertEquals(CORRECT, number("3.1±0.05", "3.15"));
        assertEquals(INCORRECT, number("3.1±0.05", "3.1501"));
        assertEquals(INCORRECT, number("100g", "1 kg"));
        assertEquals(PENDING, number("1 ms", "1"));
        assertEquals(PENDING, number("1米", "1秒"));
        assertEquals(PENDING, number("0", "0/0"));
        assertEquals(PENDING, number("x = 2", "2"));
        assertEquals(PENDING, number(null, "2"));
        assertEquals(PENDING, number("1", "9".repeat(2000)));
    }

    /** 多个空位按位置匹配，开放文本不因措辞不同自动记错。 */
    @Test
    void distinguishesObjectiveGapsAndUncertainText() {
        String type = RubricQuestionTypeEnum.FILL_IN_THE_BLANKS.getCode();
        var grade = Grading.evaluate(type, "北京||北京市；0.5", List.of(), List.of(), "北京市;1/2");
        assertEquals(CORRECT, grade.verdict());
        assertEquals(2, grade.details().size());
        assertEquals(INCORRECT, Grading.evaluate(type, "北京||北京市；0.5", List.of(), List.of(), "南京；1/2").verdict());
        assertEquals(PENDING, Grading.evaluate(type, "北京", List.of(), List.of(), "北京市").verdict());
        assertEquals(PENDING, Grading.evaluate("short_answer", "速度快", List.of(), List.of(), "很快").verdict());
        assertEquals(PENDING, Grading.evaluate("single_choice", "重复", List.of("重复","重复"), List.of(), "A").verdict());
        assertEquals(CORRECT, Grading.evaluate("multiple_choice", "AC", List.of("甲","乙","丙"), List.of(), "C,A").verdict());
        assertEquals(INCORRECT, Grading.evaluate("true_false", "√", List.of(), List.of(), "B").verdict());
    }

    /** 选项断档、仅有标签或缺失选项图时不判错，完整纯图片选项支持按字母判定。 */
    @Test
    void incompleteChoiceOrBlankNeverCreatesAMistake() {
        var picture = new pkqb.pojo.entity.QuestionResourceEntity();
        picture.setLabel("B");
        picture.setType("option_image");
        var options = List.of("A. 红色", "B. ");
        assertEquals(PENDING, Grading.evaluate("single_choice", "B", options, List.of(picture), "A").verdict());
        picture.setUrl("https://example.invalid/option.png");
        assertEquals(INCORRECT, Grading.evaluate("single_choice", "B", options, List.of(picture), "A").verdict());
        assertEquals(CORRECT, Grading.evaluate("single_choice", "B", List.of("红色"), List.of(picture), "B").verdict());
        assertEquals(PENDING, Grading.evaluate("single_choice", "B", List.of(), List.of(picture), "B").verdict());
        assertEquals(PENDING, Grading.evaluate("single_choice", "A", List.of("红色"), List.of(), "A").verdict());
        assertEquals(PENDING, Grading.evaluate("fill_in_the_blanks", "北京||", List.of(), List.of(), "北京").verdict());
    }

    /** 无效量值即使原样填写也只能自评，其他合法候选答案仍可正常匹配。 */
    @Test
    void identicalInvalidQuantitiesAreNotLiteralTextAnswers() {
        String type = RubricQuestionTypeEnum.FILL_IN_THE_BLANKS.getCode();
        for (String invalid : List.of("1/0", "1 / -0.00 cm", "8分", "3±0.1")) {
            assertEquals(PENDING, Grading.evaluate(type, invalid, List.of(), List.of(), invalid).verdict());
        }
        assertEquals(PENDING, Grading.evaluate(type, "1/0||一半", List.of(), List.of(), "1/0").verdict());
        assertEquals(CORRECT, Grading.evaluate(type, "1/0||一半", List.of(), List.of(), "一半").verdict());
        assertEquals(CORRECT, Grading.evaluate(type, "3米±2厘米", List.of(), List.of(), "302cm").verdict());
        assertEquals(INCORRECT, Grading.evaluate(type, "3米±2厘米", List.of(), List.of(), "303cm").verdict());
    }
}
