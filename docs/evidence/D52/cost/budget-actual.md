# D52 预算实耗（R01）
- mvn: compile×2(P1) + test-compile×5 + test×3 + build-classpath×1 = **11**
- 启动: arm1/arm2/arm2b/arm3/arm4/arm5v2/arm5v3 = **7**（含负向炸因修正复跑 2 次）
- mysql 直连: probe×2 + ddl-apply×3 + recon×1 = **6**
- pg: 0（审批域不触 PG）
- model: **0** —— 审批链结构性无模型调用（不进 catalog/不做 @Tool），属证明而非缺测