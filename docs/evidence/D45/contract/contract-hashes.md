# D45-R01 契约冻结件哈希清单

- 生成时间：2026-11-28（D45 契约轮 R01 终态）
- 仓/锚：AI-Learning-two-lp\M4-Java-ds @ 25d54b9（工作区未提交态，H11）
- 口径：SHA-256（十六进制小写），字节面（UTF-8 无 BOM 源文件原样）

## 契约六件套（src/main/resources/tool-catalog/）

| 文件 | 字节 | SHA256 |
|---|---:|---|
| tool-catalog.json | 7249 | b2d666c77b1253557c7473d15ea647e46035e50224c2747b8a10a4d183636f12 |
| schema/get_device_status.schema.json | 1608 | 5cf062176bd5d41ae113fe24353aaf1ffbf7e047ab6a85e60a0dbe494e540833 |
| schema/search_fault_manual.schema.json | 1700 | dc9c107b404cfec2745ab437025c996164b84774b26f5c2cb5bfd65868c78a00 |
| schema/query_ticket.schema.json | 1773 | 48cab0b96cb60875e32b4e7f0bc26f96566d4a84ea94798e69ad02478a5355b4 |
| schema/query_spare_part.schema.json | 1297 | d9dc2d6daa4a040c4c674232314d7fb84cee3fb6741136a93d16adad8b5b447c |
| permission-side-effect-matrix.json | 8528 | 5e89c76690a4ba70b6a8f5c063fd6d11e116d47324a8c656f87b20556a139cdd |

注：以上哈希为 R01 编码期修正后的终态（含 TOOL_UNSUPPORTED→TOOL_DATA_UNAVAILABLE 码名修正、
query_spare_part description 压缩至 134 字、search_fault_manual description 标点三点统一）。
运行时 ToolCatalogLoader 会对同一字节面重算摘要并与本表核对（KP10 可复核性）。

## 主码聚合（src/main/java/com/zl/d45/tool/，36 文件）

- 聚合方式：逐文件 SHA256（按相对路径字典序，`hash  相对路径` 逐行拼接后整体 SHA256）
- MAIN_FILES=36
- AGG=2977a98451a632323f151c09ae64bcf72b2f880297e429fc59849bd79d20bbc3

## 复算命令（PowerShell 7）

```powershell
$tc='D45\D45_TC_PASM\src\main\resources\tool-catalog'
Get-ChildItem $tc -Recurse -Filter *.json | ForEach-Object {
  '{0}  {1}' -f (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower(), $_.Name
}
```
