# Workbook PDF font

Noto Sans CJK TC, distributed under the SIL Open Font License 1.1; see [OFL.txt](OFL.txt).

Source: https://github.com/notofonts/noto-cjk/blob/main/Sans/Variable/TTF/NotoSansCJKtc-VF.ttf

This resource is the static `wght=400` instance produced with fontTools 4.63.0, then gzip compressed. Glyph coverage is preserved. PDFBox embeds only glyphs used by each exported document. No font is downloaded at runtime.

Source SHA-256: `6b40dd16cf1b73b5a7a0ed2472d641b60e3e85e87211abd20009f67d841425da`.

Reproduce: `fonttools varLib.instancer NotoSansCJKtc-VF.ttf wght=400 --output NotoSansCJKtc-Regular.ttf`, then gzip with a zero timestamp.
