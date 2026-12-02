# D49 门禁判定表 G-0…G-8（R01 执行轮结案）｜2026-12-02

锚 `86f3beb`｜判定时间 2026-12-02｜mvn 终态 **65/65 全绿 BUILD SUCCESS**
（`docs/temp_docs/D49/phase2-green-mvn.log`）

| 门禁 | 判据（任务书 §G 原文摘要） | 实测证据 | 判定 |
|---|---|---|---|
| **G-0** | Phase 0 五类先 RED 后 GREEN，D48 test-compile 有记录，two_spare_part_stock collation 对账 | `defect-first/phase0-defect-fix.md`；RED `phase0-red-mvn.log`（8 fail）→ GREEN `phase0-green-mvn.log`（11/11）；D48 test-compile EXIT=0；db-table-probe.md（0900_ai_ci/0 行） | ✅ |
| **G-1** | 档②③零伪造：三要素恒 null/UNKNOWN；token 扫描 `\d+\s*(件|个|套)`、`IN_STOCK` 命中=0 | SpareNoFakeStockTest 6 例 + SpareEmptyVsUnavailableTest 三分③ + T-P22 拒行不显；首轮暴露 D49-E3（档②文案含「库存 0 处」数字）已修并复绿 | ✅（修 E3 后） |
| **G-2** | 四码不互洗（EMPTY/UNSUPPORTED/DENIED/ERROR），档③禁 OK/EMPTY | T-P19 三分对照 + T-P23 四源 + `forbiddenResultCodes` 守卫在 ToolCatalog 构造（启动冒烟真实 bean 通过=构造期断言物化） | ✅ |
| **G-3** | 四类负向+禁猜齐备，各含"码+数据+台账+有效性对照"；越权与不存在同型对照表入证据 | 8 类 54 例（见 `security/spare-negative-test-report.md` §1 矩阵）；同型断言=T-P22 case②三元组等值；台账双臂=T-P19 台账例+IT | ✅ |
| **G-4** | 契约 v6 闭合：三方逐字+三守卫双臂+module 修正+F09 修复等值断言 | SpareToolContractV6Test 8 例（四方逐字含 Disabled 降档臂）+ TableDocumentIdRegressionTest 4 例；暴露 D49-E1（202 字超限）已修 | ✅（修 E1 后） |
| **G-5** | 台账 21 列、行数==调用数、无明文、@TempDir 零污染、新证据不落模块树 | 单测侧 @TempDir 全覆盖；冒烟台账 3 行==3 次 invoke、21 键、targetRef=sha256 无明文——**冒烟台账初始落模块树（yml 相对路径随工作目录漂移）已迁 repo 级** `docs/temp_docs/D49/smoke-tool-ledger.jsonl`；迁移中误删历史 8 行 ledger，已从 HEAD blob 恢复（磁盘保留口径复原，见 cases/ledger-and-porcelain.md） | ✅（处置后） |
| **G-6** | 零越界（除 A2 建表无 DDL、无业务写 SQL、无新端点、枚举未动、pom 未动、表名 ^two_） | 本轮 SELECT-only 主链；夹具 INSERT 仅 IT 面 two-fixture- 前缀+用后归零（2→0 实证）；枚举/pom/端点 diff=0；**白名单偏差登记：`ToolInvokeService` +6/-1 行**（D49-E2 既有公共面缺陷修复，契约 v6 permissionRule 原文为准据，非备件专用分支；65 例全量回归零破坏）——详见 state 偏差节 | ⚠️✅（偏差已登记） |
| **G-7** | 启动 Started+9090+catalog 6 工具 v6+spare 双工具可见+三档探测日志（无表环境打档②/③禁打成功） | `smoke-boot.log`：Started 8.451s；`/api/v1/tools/catalog` 返回 v6+6 工具+双备件条目+catalogSha256；invoke 双面 4001 TOOL_DENIED_CONTEXT（身份闸端到端生效）；**档位日志 NOT RUN**——auth 凭据表（d49_auth_principal 面）未建属本轮授权外，带身份请求无法端到端建立；档位映射已由 12 类单测断言承接 | **PARTIAL（如实，禁冒充）** |
| **G-8** | gitignore 未回滚、porcelain 除授权面为空、logs/D49 已建、D48 未坏、未 commit、temp_docs 未删、同名不覆盖 | porcelain 26 行=全授权面（13 M/?? src+契约、1 test yml、3 staged D、.gitignore、docs/evidence/D49/）；`git log -1`=86f3beb 未动；未 commit/push ✓ | ✅ |

## 结案口径

- **GREEN 主判据**：G-0…G-6/G-8 达成；G-7 档位日志臂 NOT RUN（环境授权所限，
  非测试缺陷，单测面已锁 stage 语义）。
- **两处主码缺陷修复**（D49-E2 service / D49-E3 文案）+ **一处契约修复**（D49-E1）
  均先红后绿留痕；**一处测试件缺陷**（D49-E5 前缀）由真库 IT 抓到，即守卫有效反证。
- **mvn 预算超支登记**：名义 10 次，实际 13 次（11=全量、12=修 E1-E5 后全量、
  13=终确认），超支 3 次全部为可逆动作（只读编译+内存测试+`two-fixture-` 前缀行），
  按两级制软告警继续并如实入 state。
