import { describe, expect, it } from 'vitest';
import {
  PiiRedactor,
  SafeRemoteTranslationGateway,
} from '../src/core/piiRedactor.ts';
import {
  isLoopbackUrl,
  OpenAiCompatibleTranslationAdapter,
  type TranslationPort,
  type TranslationRequest,
  type TranslationResult,
} from '../src/core/ports.ts';

describe('PiiRedactor & SafeRemoteTranslationGateway', () => {
  const redactor = new PiiRedactor();

  const SAMPLE_EMAIL = 'alice.chen@acme-corp.io';
  const SAMPLE_CN_PHONE = '13812345678';
  const SAMPLE_US_PHONE = '+1-415-555-0199';
  const SAMPLE_CARD = '4111-2222-3333-4444';
  const SAMPLE_OPENAI_KEY = 'sk-proj-AbCdEfGhIjKlMnOpQrStUvWxYz123456';
  const SAMPLE_GH_TOKEN = 'ghp_1234567890abcdefghijABCDEFGHIJ';
  const SAMPLE_GCP_KEY = 'AIzaSyD-ExampleKey1234567890abcdEFG';

  it('redacts emails, phones, payment cards, and API keys and restores exact roundtrip', () => {
    const raw = [
      `Contact ${SAMPLE_EMAIL} or call ${SAMPLE_CN_PHONE} / ${SAMPLE_US_PHONE}.`,
      `Billing card: ${SAMPLE_CARD}.`,
      `Keys: ${SAMPLE_OPENAI_KEY}, ${SAMPLE_GH_TOKEN}, ${SAMPLE_GCP_KEY}.`,
    ].join(' ');

    const redacted = redactor.redact(raw);

    expect(redacted.tokens.size).toBe(7);
    expect(redacted.masked).not.toContain(SAMPLE_EMAIL);
    expect(redacted.masked).not.toContain(SAMPLE_CN_PHONE);
    expect(redacted.masked).not.toContain(SAMPLE_US_PHONE);
    expect(redacted.masked).not.toContain(SAMPLE_CARD);
    expect(redacted.masked).not.toContain(SAMPLE_OPENAI_KEY);
    expect(redacted.masked).not.toContain(SAMPLE_GH_TOKEN);
    expect(redacted.masked).not.toContain(SAMPLE_GCP_KEY);
    expect(redacted.masked).toContain('[[MIXREAD_PII_0]]');

    const restored = redactor.restore(redacted.masked, redacted.tokens);
    expect(restored).toBe(raw);
  });

  it('restores placeholders even if a translator introduces spaces or fullwidth brackets', () => {
    const raw = `Send receipt to ${SAMPLE_EMAIL} and card ${SAMPLE_CARD}.`;
    const redacted = redactor.redact(raw);
    const mtMangled = redacted.masked
      .replace('[[MIXREAD_PII_0]]', '【【 MIXREAD_PII_0 】】')
      .replace('[[MIXREAD_PII_1]]', '[ [MIXREAD_PII_1] ]');

    expect(redactor.restore(mtMangled, redacted.tokens)).toBe(raw);
  });

  it('SafeRemoteTranslationGateway NEVER leaks raw email, phone, card, or API key to remote TranslationPort', async () => {
    const capturedRequests: TranslationRequest[] = [];
    const mockRemotePort: TranslationPort = {
      providerId: 'mock-remote',
      isLocal: false,
      async translate(req: TranslationRequest): Promise<TranslationResult> {
        capturedRequests.push(req);
        return {
          translatedText: `已翻译: ${req.text}`,
          providerId: 'mock-remote',
        };
      },
    };

    const gateway = new SafeRemoteTranslationGateway(mockRemotePort, redactor);
    const sensitiveText = `Email ${SAMPLE_EMAIL}, phone ${SAMPLE_CN_PHONE}, card ${SAMPLE_CARD}, key ${SAMPLE_OPENAI_KEY}`;

    const result = await gateway.translate({
      text: sensitiveText,
      sourceLang: 'en',
      targetLang: 'zh-CN',
    });

    expect(capturedRequests).toHaveLength(1);
    const wireText = capturedRequests[0]!.text;
    expect(wireText).not.toContain(SAMPLE_EMAIL);
    expect(wireText).not.toContain(SAMPLE_CN_PHONE);
    expect(wireText).not.toContain(SAMPLE_CARD);
    expect(wireText).not.toContain(SAMPLE_OPENAI_KEY);
    expect(redactor.containsPotentialPii(wireText)).toBe(false);

    // Caller receives cleanly restored output
    expect(result.redactedCount).toBe(4);
    expect(result.translatedText).toContain(SAMPLE_EMAIL);
    expect(result.translatedText).toContain(SAMPLE_CN_PHONE);
    expect(result.translatedText).toContain(SAMPLE_CARD);
    expect(result.translatedText).toContain(SAMPLE_OPENAI_KEY);
  });

  it('enforces strict loopback validation so non-local Ollama URLs cannot bypass PII redaction', () => {
    expect(isLoopbackUrl('http://127.0.0.1:11434/v1')).toBe(true);
    expect(isLoopbackUrl('http://localhost:11434/v1')).toBe(true);
    expect(isLoopbackUrl('http://[::1]:11434/v1')).toBe(true);
    expect(isLoopbackUrl('https://ollama.example.com/v1')).toBe(false);
    expect(isLoopbackUrl('http://127.0.0.1.attacker.io/v1')).toBe(false);

    const localOllama = new OpenAiCompatibleTranslationAdapter({
      provider: 'ollama',
      apiKey: '',
      baseUrl: 'http://127.0.0.1:11434/v1',
      model: 'qwen2.5:7b',
    });
    expect(localOllama.isLocal).toBe(true);

    const remoteOllama = new OpenAiCompatibleTranslationAdapter({
      provider: 'ollama',
      apiKey: '',
      baseUrl: 'https://remote-ollama.example.com/v1',
      model: 'qwen2.5:7b',
    });
    expect(remoteOllama.isLocal).toBe(false);
  });
});
