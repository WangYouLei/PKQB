package pkqb.classroom;

/** 学生访问作业的共同条件。发布时入册且当前仍在班，原作者仍获授权并共享同卷时才可见。 */
public final class AssignmentAccess {
    /** 查询主体为作业 a 和接收人 m。调用处还须按当前用户限定 m.user_id，按业务检查截止日。 */
    public static final String VISIBLE_ROSTER =
            " FROM class_assignment a JOIN assignment_member m ON m.assignment_id=a.id AND a.withdrawn=0 "
            + "JOIN `user` learner ON learner.id=m.user_id AND learner.deleted=0 AND learner.class_id=a.class_id "
            + "JOIN class c ON c.id=a.class_id "
            + "JOIN class_teacher t ON t.user_id=a.teacher_id AND t.class_id=a.class_id "
            + "JOIN `user` author ON author.id=t.user_id AND author.class_id=a.class_id AND author.deleted=0 "
            + "JOIN rubric shared_paper ON shared_paper.id=a.rubric_id AND shared_paper.create_id=a.teacher_id "
            + "AND shared_paper.class_id=a.class_id AND shared_paper.is_private=0 AND shared_paper.deleted=0 ";

    /** 仅提供固定查询片段。 */
    private AssignmentAccess() { }
}
