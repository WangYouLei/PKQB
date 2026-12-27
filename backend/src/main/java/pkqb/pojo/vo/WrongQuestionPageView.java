package pkqb.pojo.vo;

import pkqb.pojo.dto.WrongQuestionPageDTO;

import java.util.List;

/**
 * 个人错题分页响应。
 * @param list 当前页复习卡
 * @param total 错题总数
 * @param page 页码，从 1 开始
 * @param pageSize 每页条数
 */
public record WrongQuestionPageView(List<WrongQuestionView> list, long total, long page, long pageSize) {
    /** 分页参数沿用查询结果，隔离资源快照存储字段。 */
    public static WrongQuestionPageView from(WrongQuestionPageDTO page) {
        return new WrongQuestionPageView(page.getList().stream().map(WrongQuestionView::from).toList(),
                page.getTotal(), page.getPage(), page.getPageSize());
    }
}
