# D48 契约 v5 哈希锁（contract-hashes）

- 生成时间：2026-12-01（R01 交付轮）
- 锚点：HEAD `e9ccb0a`（D48 骨架）之上未 commit 工作区（A7 commit 前快照）
- 算法：SHA-256（Get-FileHash）

## 一、契约文件（改后 ConvertFrom-Json 全通过，无语法事故）

| 文件 | sha256 | 行数 |
| --- | --- | --- |
| tool-catalog/tool-catalog.json | `8f6ab0ecaa8cdbfcef63eba59f5ab6372d94bcdaf303b7854e7de7ee4b09f279` | 133 |
| tool-catalog/permission-side-effect-matrix.json | `2a76b68b61b660663cde9138d44f4aebae3fcb2a4dd4f5bd1c941320482e9ba0` | 168 |
| schema/query_ticket.schema.json | `15af176f41879df5ba0053f8f8a26309be63ffb35d3fb66c79d496b93ecf2716` | 35 |
| schema/get_ticket_detail.schema.json | `a02f8d8dfee5ef1198c11ec984eabc76ca843a8a001980edfdabe3941e1c5e5e` | 23 |
| schema/search_fault_manual.schema.json（v4 遗留未动） | `1c5b0e47ad646f5f70f2d4ea81a8cf6905c50aa4f88babc9e38a0e93e4ae6b15` | 40 |
| schema/get_device_status.schema.json（未动） | `d3f8a67b28da9c1a7fcb5d22a5c60f7faa26e4989b6d4401b411469066ba4adc` | 35 |
| schema/query_spare_part.schema.json（未动） | `d9dc2d6daa4a040c4c674232314d7fb84cee3fb6741136a93d16adad8b5b447c` | 28 |

## 二、运行时一致性实证（KP10 闭环）

启动冒烟（2026-12-01 10:06）GET `/api/v1/tools/catalog` 响应内 `catalogSha256`：

```
8f6ab0ecaa8cdbfcef63eba59f5ab6372d94bcdaf303b7854e7de7ee4b09f279
```

**与磁盘文件哈希逐字节一致**——装载面=发布面，无 classpath 陈旧副本。

## 三、v5 变更摘要（相对 v4）

1. catalogVersion v4→v5；tools 4→5（净新增 `get_ticket_detail`）。
2. **F19 修正**：`module` 骨架残留错字 `D48/D48_ROFKRT` → `D48/D48_WOQADT`（CT-1 锁定禁回退）。
3. `query_ticket`：dataAvailability UNAVAILABLE→**SESSION_DERIVED**；possibleReasonCodes 6 项含重复→10 项去重（D-03 移交闭合）；description 重写候选口径（三方逐字，CT-3 锁）。
4. `query_spare_part`：possibleReasonCodes 5→4 去重（不变量①）。
5. matrix v3→v4：rows 4→5；工单类三行 forbiddenFields 补 {userId,tenantId,deptId,role,sessionId(,deviceId)}；testCases 12→18（T-P13~18）；notImplemented 重写（工单主数据仍不存在口径）。
6. 两工单 schema description 与 catalog 逐字；get_ticket_detail 新 schema（pattern `^CAND-[0-9a-f]{12}$`、required、additionalProperties=false）。

## 四、结构守卫（ToolCatalog.validateD48Invariants，构造期拒载）

| 不变量 | 拒绝条件 | 实证用例 |
| --- | --- | --- |
| ① 码表去重 | possibleReasonCodes 含重复 | CT-4（篡改注入→拒载+消息含"含重复码"） |
| ② 两集不相交 | matrix 行 forbiddenFields ∩ allowedFields ≠ ∅ | CT-5（注入 ticketRef→拒载） |
| ③ XOR 等价 | oneOfGroups 与 schema.oneOf 符号集/分支数不等价 | CT-6（删单侧→拒载；两侧同删→放行） |

**事故账**：不变量③首版实现把"1 组 2 符号"误写成"组数==分支数"，run2 全量 39 红被结构性杀死
（get_device_status 拒载）——守卫本身被守卫测试抓虫，登记 D-17。
