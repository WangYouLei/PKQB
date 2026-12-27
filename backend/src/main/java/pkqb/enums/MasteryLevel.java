package pkqb.enums;

/** 错题掌握等级，沿用 wrong_question.mastery_level 编码。 */
public enum MasteryLevel {
    /** 未掌握。 */
    NEW(0),
    /** 初步掌握。 */
    LEARNING(1),
    /** 基本掌握。 */
    FAMILIAR(2),
    /** 完全掌握，不再自动安排复习。 */
    MASTERED(3);

    /** 持久化数值。 */
    private final int code;

    MasteryLevel(int code) {
        this.code = code;
    }

    /** 返回接口和数据库使用的等级编码。 */
    public int code() {
        return code;
    }

    /** 按连续答对次数判定，历史总次数和低易度不再阻止恢复。 */
    public static MasteryLevel fromStreak(int streak) {
        if (streak >= 5) return MASTERED;
        if (streak >= 3) return FAMILIAR;
        return streak > 0 ? LEARNING : NEW;
    }
}
