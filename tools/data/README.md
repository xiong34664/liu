# 构建辅助数据

`TSCharacters.txt`、`TSPhrases.txt` 来自 OpenCC 项目（Apache License 2.0）：

- 来源：https://github.com/BYVoid/OpenCC/tree/master/data/dictionary
- 用途：`tools/build_cities.py` 生成 GeoNames 城市数据集时把备选中文名转为简体中文。
- 仅构建期使用，不打包进 App。

GeoNames 数据来源（CC BY 4.0）：

- https://download.geonames.org/export/dump/cities15000.zip
- https://download.geonames.org/export/dump/alternateNamesV2.zip
- https://download.geonames.org/export/dump/admin1CodesASCII.txt
