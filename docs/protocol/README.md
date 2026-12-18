# 尼康 PTP 协议逆向与实证参考

本目录保留长期查阅所需的协议逆向数据与工具（与构建无关）：

- `z6ii-prop-census.html`：Nikon Z 6_2 全量 339 项属性实机普查报告（可浏览器打开搜索）。
- `zchuan-reference.md`：早期抓包实证、配对握手与操作码出处归档。
- `parse_ptpip_pcap.py`：PCAPdroid PTP/IP 流量解析脚本。
- `props_array.txt` / `props_parsed.tsv`：属性码原始对照表。
- `ykt/`、`zc/`：影控台与 Z 传双通道逆向报告与 CSV 字典。

> **注意**：CSV 备注为跨机型合集，存在机型差异与错标；新增属性枚举与读写能力一律以真机 `0x1014 GetDevicePropDesc` 返回为准。
