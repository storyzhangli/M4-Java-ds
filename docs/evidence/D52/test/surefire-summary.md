# D52 surefire 终态（run3 全绿）

- 总计：**Tests run: 64, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS**
- 十族分布（run3 实录）：
  - [INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.381 s -- in T7 ������ֻ׷�� + ���ʧ�ܻع�
  - [INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.146 s -- in T3 ��Ȩ�棺��֤ǰ����ҵ�� + �Ա����������
  - [INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.002 s -- in T5 ���� CAS���� ADMIN �沢����5 �� + ��̬Ψһ����
  - [INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.217 s -- in T1 ģ�Ͳ��ɴ�����֤����P-1 ��Լ�� + P-3 �����棩
  - [INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.612 s -- in T6 �ط�(201) vs ��ͻ(4095) ��ʽ�Ա�
  - [INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.558 s -- in T4 �����ݵ��طţ���� uk + ��ȷ���ԣ�
  - [INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.683 s -- in T9 ���루ͬ��ͬ�Σ�+ T9b ��� JSONL?DB ���ֶζ���
  - [INFO] Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.087 s -- in T10 ������Լ/����/ö�ٻع���
  - [INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.114 s -- in T2 װ������ J1/J2/J3/P-2�������ը + �Ϸ����������ˣ�
  - [INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.202 s -- in T8 ���ڣ�������߽� + ��ͼ̬�Ƶ� + TTL У��

## 三轮收敛记录（断言校准，非主码返工）
- run1: 10 失败（8F+2E）根因四类：① T1 七名清单抄自记忆与目录真身不符（实测含 get_device_status/get_spare_part_stock）；② PO setter 按记忆造字段（CommentHash/DeadlineAt 不存在，以 TwoTicketApprovalPO 18 列实测为准）；③ 手工装配不经 Spring 生命周期（@PostConstruct validateTtl 显式调用；无代理→审计臂拆分：码断言 + 手工事务回滚臂）；④ matrix 字段名 tool→toolName、evidenceAnchor 长中文句需正则摘路径。
- run2: 3 失败——5003 断言枚举 vs int；T10-8 自家在途锚误扫（收敛为跨代锚 D50/D51）；T7-3 连带残留。
- run3: 64/64 全绿 Skipped=0（真库臂全执行，BLOCKED=0）。
- 夹具对账：two_ticket_draft=0 / two_ticket_approval=0（recon-after-tests.txt）。
