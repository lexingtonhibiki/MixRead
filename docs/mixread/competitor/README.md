# 程序猿小说逆向资料

分析样本包名 `com.ansersion.beecom`，版本 `1399999`，APK SHA-256 为 `b7493837fae6675ca2f100eabfdb33d02383a63d4f00f1cbdc0ce0c94cb714e1`。同 TXT 既有实测的冷启截图读回中位数是 1.315 秒，包含截图采样和传输。

[和本次基线一起下载两个逆向压缩包](https://github.com/lexingtonhibiki/MixRead/releases/tag/r13-preview)。包打开后保留原始相对目录。

| 归档 | 内容 | SHA-256 |
| --- | --- | --- |
| `programmer-novel-jadx-partial.zip` | 5,818 个已有 JADX Java 文件。SSA 阶段中断，导出有缺漏。 | `9f6e287785b103c2803a0607c3e1eeff5447a9d7a55332dd88aecf3ce540f932` |
| `programmer-novel-dexdump.zip` | 四份完整 DEX 指令清单及覆盖、定位记录。核对了 18,019 个类与 122,526 个带代码的方法。 | `961c8ba971cc9d82055316a208e379fdbf4352661df103940e474ab677483112` |

[静态结论及限制](static-audit.md) · [DEX 覆盖数据](coverage.json)。`methods/` 提供独立的按方法抽取及失败记录。原 APK 与 APK 中内置书源留在本地。
