# Official Nothing Glyph SDK (`GlyphSDK.aar`)

The proprietary Nothing Glyph Developer Kit binary is not redistributed in this repository.

## Setup

Download `sdk/glyph-matrix-sdk-2.0.aar` from the official repository:

- https://github.com/Nothing-Developer-Programme/Glyph-Developer-Kit

Save it into this directory as `GlyphSDK.aar`:

```bash
curl -L -o app/libs/GlyphSDK.aar \
  https://raw.githubusercontent.com/Nothing-Developer-Programme/Glyph-Developer-Kit/main/sdk/glyph-matrix-sdk-2.0.aar
```

(The Glyph SDK and GlyphMatrix SDK share this single AAR.)

> **Note:** `app/libs/GlyphSDK.aar` is listed in `.gitignore` so it won't be committed accidentally.
