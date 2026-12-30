import type { TranslationPort, TranslationRequest, TranslationResult } from './ports.ts';

export interface RedactedText {
  readonly masked: string;
  readonly tokens: ReadonlyMap<string, string>;
}

interface PiiRule {
  readonly name: string;
  readonly pattern: RegExp;
}

/**
 * Ordered PII redaction rules (most specific secrets first so API keys/tokens
 * never partially collide with phone/card numeric patterns).
 */
const PII_RULES: readonly PiiRule[] = [
  {
    name: 'api-key',
    pattern:
      /\b(?:sk-(?:proj-|ant-)?[A-Za-z0-9_-]{16,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|AIza[0-9A-Za-z_-]{20,}|AKIA[0-9A-Z]{16}|xox[baprs]-[0-9A-Za-z-]{10,}|Bearer\s+[A-Za-z0-9._~+/-]{20,}=*)\b/g,
  },
  {
    name: 'email',
    pattern: /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g,
  },
  {
    name: 'card',
    pattern: /(?<!\d)(?:\d{4}[-\s]?){3}\d{1,7}(?!\d)/g,
  },
  {
    name: 'cn-phone',
    pattern: /(?<!\d)(?:\+?86[-\s]?)?1[3-9]\d{9}(?!\d)/g,
  },
  {
    name: 'intl-phone',
    pattern:
      /(?<!\d)(?:\+\d{1,3}[-\s.]?\(?\d{1,4}\)?[-\s.]?\d{3,4}[-\s.]?\d{3,4}|\(\d{3}\)[-\s.]?\d{3}[-\s.]?\d{4}|\d{3}[-\s.]\d{3}[-\s.]\d{4})(?!\d)/g,
  },
];

function isValidCardCandidate(raw: string): boolean {
  const digitsOnly = raw.replace(/\D/g, '');
  return digitsOnly.length >= 13 && digitsOnly.length <= 19;
}

/**
 * Mandatory local PII redactor (mirrors Lean 4 `remote_translation_requires_pii_redaction`
 * and Kotlin `PiiRedactor`).
 *
 * Replaces emails, phone numbers, payment cards, and API keys/tokens with reversible
 * `[[MIXREAD_PII_i]]` placeholders BEFORE any network request leaves the browser.
 */
export class PiiRedactor {
  redact(input: string): RedactedText {
    if (!input) {
      return { masked: input, tokens: new Map() };
    }

    const tokens = new Map<string, string>();
    const reverse = new Map<string, string>();
    let nextIndex = 0;

    let masked = input;
    for (const rule of PII_RULES) {
      const re = new RegExp(rule.pattern.source, rule.pattern.flags);
      masked = masked.replace(re, (match) => {
        if (match.startsWith('[[MIXREAD_PII_') && match.endsWith(']]')) {
          return match;
        }
        if (rule.name === 'card' && !isValidCardCandidate(match)) {
          return match;
        }
        const existing = reverse.get(match);
        if (existing) return existing;
        const placeholder = `[[MIXREAD_PII_${nextIndex++}]]`;
        tokens.set(placeholder, match);
        reverse.set(match, placeholder);
        return placeholder;
      });
    }

    return { masked, tokens };
  }

  restore(maskedText: string, tokens: ReadonlyMap<string, string>): string {
    if (!maskedText || tokens.size === 0) {
      return maskedText;
    }
    let output = maskedText;
    for (const [placeholder, original] of tokens.entries()) {
      // Exact match first, plus tolerance for translators inserting spaces or fullwidth brackets
      const idxMatch = placeholder.match(/^(\[\[MIXREAD_PII_(\d+)\]\])$/);
      if (idxMatch) {
        const idx = idxMatch[2];
        const tolerantRe = new RegExp(
          `(?:\\[\\s*\\[|【\\s*【)\\s*MIXREAD_PII_${idx}\\s*(?:\\]\\s*\\]|】\\s*】)`,
          'g',
        );
        output = output.replace(tolerantRe, () => original);
      } else {
        output = output.split(placeholder).join(original);
      }
    }
    return output;
  }

  containsPotentialPii(input: string): boolean {
    return this.redact(input).tokens.size > 0;
  }
}

export const defaultPiiRedactor = new PiiRedactor();

/**
 * Architectural choke-point enforcing `remote_translation_requires_pii_redaction`:
 * ALL remote (`!port.isLocal`) translation calls MUST pass through `PiiRedactor.redact`
 * before touching the wire, and placeholders are restored locally afterward.
 */
export class SafeRemoteTranslationGateway implements TranslationPort {
  readonly providerId: string;
  readonly isLocal: boolean;

  constructor(
    private readonly port: TranslationPort,
    private readonly redactor: PiiRedactor = defaultPiiRedactor,
  ) {
    this.providerId = port.providerId;
    this.isLocal = port.isLocal;
  }

  async translate(request: TranslationRequest): Promise<TranslationResult> {
    if (this.port.isLocal) {
      const result = await this.port.translate(request);
      return {
        ...result,
        redactedCount: 0,
      };
    }

    const redacted = this.redactor.redact(request.text);
    const sanitizedRequest: TranslationRequest = {
      ...request,
      text: redacted.masked,
    };

    const rawResult = await this.port.translate(sanitizedRequest);
    const restoredText = this.redactor.restore(rawResult.translatedText, redacted.tokens);

    return {
      ...rawResult,
      translatedText: restoredText,
      redactedCount: redacted.tokens.size,
    };
  }
}
