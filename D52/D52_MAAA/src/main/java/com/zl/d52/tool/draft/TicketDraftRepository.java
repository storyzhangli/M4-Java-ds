package com.zl.d52.tool.draft;

import com.zl.d52.tool.port.DataUnavailableException;

/**
 * 工单草稿仓储端口（任务书 §7.1 N4）。
 *
 * <p><b>三法封闭，且刻意没有第四法</b>：{@code findByKey} / {@code insertReturningExisting} /
 * {@code countByKey}。不存在 {@code update*}、{@code delete*}、{@code saveOrUpdate}、
 * {@code removeById} 任何形态——这不是「还没来得及写」，而是 任务书 §5.2 I3/I4 的结构化落法：
 * 「仅 INSERT 单表」「状态单调只进待审批」如果只写在注释里，下一个人加个 update 就破功，
 * 所以接口面本身即边界，由 {@code TicketDraftWriteGuardNegativeTest} 以反射枚举全部方法名锁死。</p>
 *
 * <p>同理，本接口<b>不继承</b> {@code com.baomidou.mybatisplus.extension.repository.Repository}
 * 一类自带 {@code remove/update} 面的基类——继承即白送四个违令方法。</p>
 *
 * <p>并发正确性的落点在库层唯一键 {@code uk_two_ticket_draft_key}，不在本接口：
 * 任何实现都必须保证「同键两次调用后，库中恰一行」（任务书 §6.1）。</p>
 */
public interface TicketDraftRepository {

    /**
     * 按幂等键回读。
     *
     * @return 命中行；<b>无行返回 {@code null}</b>（「不存在」是合法业务态，禁抛异常、
     *         禁返回一条造出来的空壳行）
     */
    TwoTicketDraftPO findByKey(String idempotencyKey);

    /**
     * 幂等插入（任务书 §3.1 修正形态）：
     * {@code check → insert → catch DuplicateKeyException → read-back → 返回同一份}。
     *
     * <p>与既有先例 {@code MybatisPromptTemplateVersionRepository#archive} 的关键差异：
     * 那边是「归档失败可忽略」（{@code catch → ignored}），这边是「调用方必须拿到标识」，
     * 所以撞键后<b>必须回读</b>；回读为空时禁返回 {@code null}、禁伪装 reused，
     * 而是抛 {@code DataUnavailableException} 交 service 落
     * {@code TOOL_DATA_UNAVAILABLE}（任务书 §6.3 表末行）。</p>
     *
     * @param po 待插入行，{@code idempotencyKey}/{@code draftId} 必须已由
     *           {@link TicketDraftIdempotencyPolicy} 计算完成
     * @return 放行态决策件：本次新建 {@code reused=false}；同键已存在 {@code reused=true}
     *         且 {@code draftId} 为库中既有行的标识
     * @throws DataUnavailableException 撞键后回读为空
     */
    TicketDraftDecision insertReturningExisting(TwoTicketDraftPO po);

    /**
     * 同键行数（并发族与对账断言面）。
     *
     * <p>存在意义：任务书 §9.2 否决线 3 明令「断言只写没有异常抛出而不查库计数 → 无法证伪
     * 生成了 3 行但返回了第 1 行」。本方法就是那条「查库计数」的合法入口，
     * 期望值恒为 0 或 1（唯一约束在位时不可能 ≥2）。</p>
     */
    long countByKey(String idempotencyKey);
}
