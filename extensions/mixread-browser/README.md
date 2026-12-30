# MixRead v3 Browser Extension (MV3 — Chrome / Edge / Firefox)

Ultra-lightweight, zero-framework, pure TypeScript MV3 extension implementing MixRead v3's **Selective Inline Immersion** architecture (`< 150 KB` total unpacked bundle, `< 3 ms` typical O(N) DOM scan).

## Modes

1. **Mode A (`modeA_ZhToTarget`)**: Sparse inline replacement on Chinese web pages with calm editorial typography (toggleable subtle `-6°` italic + understated `<ruby>` annotation, zero blue pills).
2. **Mode B (`modeB_EnDocKeep` + `ImmersiveTranslateBridge`)**: Marks 3%–5% target English terms with W3C `<span translate="no" class="notranslate" data-mixread="keep">` + subtle `<rt>` gloss so Chrome/Edge/Google Translate and Immersive Translate keep them untranslated. Includes an idle-debounced, strictly idempotent `MutationObserver` bridge for `.immersive-translate-target-inner` and `[data-immersive-translate-walked]`.
3. **Mode C (`modeC_LightTranslateKeep`)**: Viewport-only (`IntersectionObserver`) paragraph translation routed through `SafeRemoteTranslationGateway` (mandatory local PII redaction of emails, phones, cards, and API keys before any remote request), preserving 3%–5% target English terms inline in a single calm reading stream.

## Local Build & Test

```bash
npm install
npm run typecheck
npm test
npm run build
```

## Loading Unpacked

- **Chrome / Edge**: Open `chrome://extensions` (or `edge://extensions`), enable **Developer mode**, click **Load unpacked**, and select `extensions/mixread-browser/dist/`.
- **Firefox (121+)**: Open `about:debugging#/runtime/this-firefox`, click **Load Temporary Add-on…**, and select `extensions/mixread-browser/dist/manifest.json`.
