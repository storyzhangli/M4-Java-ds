# cases/budget-and-whitelist-deviations.md｜预算执行与白名单偏差登记

## 预算实况（两级制：可逆软告警继续/不可逆硬熔断——记忆 p1_AV8cMdPQrrU two 线执行态）

| 预算项 | 名义 | 实际 | 状态 |
|---|---|---|---|
| mvn | 10 | **13**（超 3） | 超支登记。全部为可逆动作（只读编译/内存单测/two-fixture 前缀行自清），未触发硬熔断条件；超支根因=契约缺陷 D49-E1 与基座修正轮，如实入账 |
| 应用启动 | ≤2 | 1 | ✓（冒烟单轮，进程 pid 24152/2376 已回收） |
| 建表 | 0（A2 已建毕禁再建） | 0 | ✓（本轮零 DDL；updated_at 无默认值登记不改表） |
| 真实模型调用 | 0 | 0 | ✓（全链离线/内存 fake/真库只 SELECT+前缀夹具） |

## §7.1 白名单偏差（逐条）

1. **ToolInvokeService +6/-1 行（超出"D-04 service 鉴权分支零改动"字面）**
   - 性质：既有公共面真实缺陷修复（D49-E2）——代码把所有 RetrievalException 洗成
     DENIED，与自身 R02 注释（"AUTH_* 复用码表"）及契约 v6 permissionRule 原文
     （"非 AUTH_FORBIDDEN 上抛 TOOL_UPSTREAM_ERROR 禁伪装"）双重矛盾。
   - 准据：元规则「注释与契约冲突以契约原文为准」（记忆 p1_AViegqlosYU D49-one 线
     制度化，two 线同源适用）；修复=把行为对齐契约声明，非新增备件专用鉴权分支。
   - 影响验证：全量 65 例（含 fault_manual/ticket 既有面）零回归。
   - 处置：**请用户验收时复核此 6 行 diff**；如需回滚则该伪装缺陷回到"待修登记"。
2. **DisabledSparePartQueryAdapter.STAGE3_MESSAGE / TwoSparePartStockRepository.
   STOCK_COLUMNS 由包私有改 public**：跨包测试断言可达性所需，语义零变化。
3. **src/test/resources/application-tool.yml（Phase 1 已建）本轮未再动**；测试运行
   经 `-Dsurefire.spring.profile=tool` 消费 ✓。

## 执行轮纪律遵守自证

- 未 commit/未 push（A7 未授权）✓（git log -1=86f3beb）
- 未删 temp_docs ✓；同名证据加语义后缀未覆盖 ✓
- 真库操作仅：SELECT 探测 + two-fixture- 前缀 INSERT/DELETE + 误前缀 2 行精确
  IN 清理（无用户数据触达——表为本轮 A2 新建且 0 行基线）✓
