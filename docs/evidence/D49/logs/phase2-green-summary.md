# logs/phase2-green-summary.md｜终态测试轮判定行（源：docs/temp_docs/D49/phase2-green-mvn.log）

命令：模块目录 `mvn -o test -Dsurefire.spring.profile=tool
-Dpdfbox.fontcache=E:\…\docs\temp_docs\D49\pdfbox-cache`（离线，JAVA_HOME=JDK21）

```
[INFO] Tests run: 4, Failures: 0, Errors: 0 -- com.zl.d49.knowledge.table.TableDocumentIdRegressionTest
[INFO] Tests run: 6, Failures: 0, Errors: 0 -- com.zl.d49.tool.SpareEmptyVsUnavailableTest
[INFO] Tests run: 6, Failures: 0, Errors: 0 -- com.zl.d49.tool.SpareFieldWhitelistTest
[INFO] Tests run: 4, Failures: 0, Errors: 0 -- com.zl.d49.tool.SpareNamingGuardTest
[INFO] Tests run: 6, Failures: 0, Errors: 0 -- com.zl.d49.tool.SpareNoFakeStockTest
[INFO] Tests run: 7, Failures: 0, Errors: 0 -- com.zl.d49.tool.SparePermissionDenialTest
[INFO] Tests run: 7, Failures: 0, Errors: 0 -- com.zl.d49.tool.SpareSourceFailureTest
[INFO] Tests run: 7, Failures: 0, Errors: 0 -- com.zl.d49.tool.SpareStaleDataTest
[INFO] Tests run: 1, Failures: 0, Errors: 0 -- com.zl.d49.tool.SpareStockFixtureTest
[INFO] Tests run: 3, Failures: 0, Errors: 0 -- com.zl.d49.tool.SpareTableProbeAbsentTest
[INFO] Tests run: 8, Failures: 0, Errors: 0 -- com.zl.d49.tool.SpareToolContractV6Test
[INFO] Tests run: 6, Failures: 0, Errors: 0 -- com.zl.d49.tool.SpareUnitTypingTest
[INFO] Tests run: 65, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS   EXIT=0
```

- Phase 2 新增九类 54 例 + Phase 0 三类 11 例 = 65；D49 模块 test 目录自此非零
  （"test=0 第 5 次连坐"结清）。
- SpareStockFixtureTest=真库件（ai_db 127.0.0.1:3306，`two-fixture-` 前缀清理归零
  对账在类内 @AfterAll 断言，过程见 cases/it-two-fixture-reconciliation.md）。
