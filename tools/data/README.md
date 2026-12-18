# 构建辅助数据

`TSCharacters.txt`、`TSPhrases.txt` 来自 OpenCC 项目（Apache License 2.0）：

- 来源：https://github.com/BYVoid/OpenCC/tree/master/data/dictionary
- 用途：`tools/build_cities.py` 生成 GeoNames 城市数据集时把备选中文名转为简体中文。
- 仅构建期使用，不打包进 App。

GeoNames 数据来源（CC BY 4.0，2026-12-18 从官方 dump 下载）：

- https://download.geonames.org/export/dump/cities15000.zip
- https://download.geonames.org/export/dump/alternateNamesV2.zip
- https://download.geonames.org/export/dump/admin1CodesASCII.txt
- https://download.geonames.org/export/dump/admin2Codes.txt
- https://download.geonames.org/export/dump/CN.zip
- https://download.geonames.org/export/dump/TW.zip

生成命令：

```sh
python3 tools/build_cities.py --src-dir /tmp/geonames --out app/src/main/assets/cities15000.tsv
python3 tools/test_build_cities.py
```
