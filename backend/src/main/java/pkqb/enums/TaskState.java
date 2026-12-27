package pkqb.enums;

/** 上传任务内部状态。接收、排队和执行对旧客户端统一显示为 RUNNING。 */
public enum TaskState {
    /** 登记成功，原件尚未确认暂存。 */
    RECEIVING,
    /** 暂存完成，待工作线程领取。 */
    QUEUED,
    /** 已领取，当前执行编号持有短期租约。 */
    RUNNING,
    /** 结果已提交。 */
    SUCCESS,
    /** 任务终止，查看提示后可重新提交。 */
    FAILED;

    /** 判断是否已停止执行且允许清理原件。 */
    public boolean terminal() {
        return this == SUCCESS || this == FAILED;
    }
}
