# D49 执行轮库面复核探测（只读，无 DDL/DML）

- 时间：
2026-12-02 16:06:23
- 驱动：D:\SoftwareInstall\Apache\repository\com\mysql\mysql-connector-j\8.0.31\mysql-connector-j-8.0.31.jar
- 口径：information_schema + count(*) 只读；档①开工基线（P0-2/P0-3 依据）


## 1. SpareProbe（历史表格轨存在性，d49_table_* 只探测禁建表）
TABLE d49_table_extract exists=false
TABLE d49_table_row exists=false
TABLE d48_table_extract exists=false
TABLE knowledge_document exists=true
  rows=18
EXTRACT LIST ERR Table 'ai_db.d49_table_extract' doesn't exist
ROW MATCH ERR Table 'ai_db.d49_table_row' doesn't exist

## 2. TwoTableCheck（two_/one_/%spare% 隔离表清单）
DB one_document_chunk_index | utf8mb4_0900_ai_ci
DB one_document_vector_index | utf8mb4_0900_ai_ci
DB two_spare_part_stock | utf8mb4_0900_ai_ci
DB two_vector_chunk_index | utf8mb4_0900_ai_ci
DB two_vector_index_task | utf8mb4_0900_ai_ci

## 3. RecheckStockTable（two_spare_part_stock 存在性/collation/列可空性/行数对账）
STOCK TABLE exists=true collation=utf8mb4_0900_ai_ci
STOCK ROWS=0
SCOL id | null | null=NO | bigint
SCOL part_code | utf8mb4_0900_ai_ci | null=NO | varchar
SCOL part_name | utf8mb4_0900_ai_ci | null=YES | varchar
SCOL device_model | utf8mb4_0900_ai_ci | null=YES | varchar
SCOL stock_quantity | null | null=YES | bigint
SCOL stock_unit | utf8mb4_0900_ai_ci | null=YES | varchar
SCOL availability | utf8mb4_0900_ai_ci | null=NO | varchar
SCOL data_as_of | null | null=YES | datetime
SCOL updated_at | null | null=NO | datetime
SCOL source_ref | utf8mb4_0900_ai_ci | null=YES | varchar
SCOL tenant_id | utf8mb4_0900_ai_ci | null=YES | varchar
SCOL dept_id | utf8mb4_0900_ai_ci | null=YES | varchar
SCOL device_id | utf8mb4_0900_ai_ci | null=YES | varchar
SCOL record_hash | utf8mb4_0900_ai_ci | null=YES | char
SCOL created_at | null | null=NO | datetime

## 4. CollationProbe（全表清单节选 + knowledge_document 列级 collation——归因 join 基准）
T d41_table_extract | utf8mb4_general_ci | ~0
T d41_table_row | utf8mb4_general_ci | ~0
T d42_table_extract | utf8mb4_general_ci | ~0
T d42_table_row | utf8mb4_general_ci | ~0
T d43_table_extract | utf8mb4_general_ci | ~0
T d43_table_row | utf8mb4_general_ci | ~0
T d44_table_extract | utf8mb4_general_ci | ~0
T d44_table_row | utf8mb4_general_ci | ~0
T one_document_chunk_index | utf8mb4_0900_ai_ci | ~8
T one_document_vector_index | utf8mb4_0900_ai_ci | ~6
T two_spare_part_stock | utf8mb4_0900_ai_ci | ~0
T two_vector_chunk_index | utf8mb4_0900_ai_ci | ~8
T two_vector_index_task | utf8mb4_0900_ai_ci | ~3
KCOL id | null | bigint
KCOL document_id | utf8mb4_0900_ai_ci | varchar
KCOL source_system | utf8mb4_0900_ai_ci | varchar
KCOL source | utf8mb4_0900_ai_ci | varchar
KCOL title | utf8mb4_0900_ai_ci | varchar
KCOL version | null | int
KCOL status | utf8mb4_0900_ai_ci | varchar
KCOL file_name | utf8mb4_0900_ai_ci | varchar
KCOL content_type | utf8mb4_0900_ai_ci | varchar
KCOL file_size | null | bigint
KCOL lifecycle_status | utf8mb4_0900_ai_ci | varchar
KCOL content_hash | utf8mb4_0900_ai_ci | varchar
KCOL content_length | null | bigint
KCOL error_code | utf8mb4_0900_ai_ci | varchar
KCOL error_message | utf8mb4_0900_ai_ci | varchar
KCOL created_at | null | datetime
KCOL updated_at | null | datetime
KCOL tenant_id | utf8mb4_0900_ai_ci | varchar
KCOL dept_id | utf8mb4_0900_ai_ci | varchar
KCOL device_id | utf8mb4_0900_ai_ci | varchar
(全表共 48 张，此处仅节选与本轮相关行；完整 45 表清单见编制轮留痕 C13)
