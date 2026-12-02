STATEMENTS=1
EXEC >> CREATE TABLE IF NOT EXISTS `two_spare_part_stock` ( `id` BIGINT NOT NU ...
APPLIED=OK
TABLE two_spare_part_stock collation=utf8mb4_0900_ai_ci
COL id | null=NO | bigint | -
COL part_code | null=NO | varchar | utf8mb4_0900_ai_ci
COL part_name | null=YES | varchar | utf8mb4_0900_ai_ci
COL device_model | null=YES | varchar | utf8mb4_0900_ai_ci
COL stock_quantity | null=YES | bigint | -
COL stock_unit | null=YES | varchar | utf8mb4_0900_ai_ci
COL availability | null=NO | varchar | utf8mb4_0900_ai_ci
COL data_as_of | null=YES | datetime | -
COL updated_at | null=NO | datetime | -
COL source_ref | null=YES | varchar | utf8mb4_0900_ai_ci
COL tenant_id | null=YES | varchar | utf8mb4_0900_ai_ci
COL dept_id | null=YES | varchar | utf8mb4_0900_ai_ci
COL device_id | null=YES | varchar | utf8mb4_0900_ai_ci
COL record_hash | null=YES | char | utf8mb4_0900_ai_ci
COL created_at | null=NO | datetime | -
IDX idx_two_spare_avail (availability,data_as_of)
IDX idx_two_spare_tenant (tenant_id,dept_id)
IDX PRIMARY (id)
IDX uk_two_spare_part_code (part_code)
ROWS=0
