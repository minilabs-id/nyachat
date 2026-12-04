const ENVELOPE_VERSION = 1;
const KDF = 'PBKDF2WithHmacSHA256';
const CIPHER_NAME = 'AES/GCM/NoPadding';
const DEFAULT_ITERATIONS = 600_000;
const MAX_DECRYPT_ITERATIONS = 10_000_000;
const SALT_BYTES = 16;
const IV_BYTES = 12;
const APP_TAG = 'Nyachat';
const AAD_BYTES = new TextEncoder().encode(`Nyachat-backup-envelope:${ENVELOPE_VERSION}`);

function bytesToBase64(bytes: Uint8Array): string {
  let binary = '';
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunkSize));
  }
  return btoa(binary);
}

function base64ToBytes(b64: string): Uint8Array {
  const binary = atob(b64.trim());
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    out[i] = binary.charCodeAt(i);
  }
  return out;
}

function toArrayBuffer(bytes: Uint8Array): ArrayBuffer {
  const copy = new Uint8Array(bytes.byteLength);
  copy.set(bytes);
  return copy.buffer;
}

async function deriveKey(
  passphrase: string,
  salt: Uint8Array,
  iterations: number,
  usage: KeyUsage[]
): Promise<CryptoKey> {
  const raw = await crypto.subtle.importKey(
    'raw',
    new TextEncoder().encode(passphrase),
    'PBKDF2',
    false,
    ['deriveKey']
  );
  return crypto.subtle.deriveKey(
    {
      name: 'PBKDF2',
      salt: toArrayBuffer(salt),
      iterations,
      hash: 'SHA-256',
    },
    raw,
    { name: 'AES-GCM', length: 256 },
    false,
    usage
  );
}

export function isEncryptedEnvelope(json: string): boolean {
  try {
    const root = JSON.parse(json) as { encrypted?: unknown; app?: unknown };
    return root.encrypted === true && root.app === APP_TAG;
  } catch {
    return false;
  }
}

export async function encryptToEnvelope(
  plaintext: string,
  passphrase: string,
  iterations = DEFAULT_ITERATIONS
): Promise<string> {
  if (!passphrase) throw new Error('Passphrase tidak boleh kosong');
  const salt = crypto.getRandomValues(new Uint8Array(SALT_BYTES));
  const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
  const key = await deriveKey(passphrase, salt, iterations, ['encrypt']);

  const ctBuffer = await crypto.subtle.encrypt(
    {
      name: 'AES-GCM',
      iv: toArrayBuffer(iv),
      additionalData: toArrayBuffer(AAD_BYTES),
      tagLength: 128,
    },
    key,
    new TextEncoder().encode(plaintext)
  );

  return JSON.stringify({
    app: APP_TAG,
    encrypted: true,
    envelope: ENVELOPE_VERSION,
    kdf: KDF,
    iterations,
    salt: bytesToBase64(salt),
    cipher: CIPHER_NAME,
    iv: bytesToBase64(iv),
    data: bytesToBase64(new Uint8Array(ctBuffer)),
  });
}

export async function decryptEnvelope(
  envelopeJson: string,
  passphrase: string
): Promise<string | null> {
  try {
    const root = JSON.parse(envelopeJson) as Record<string, unknown>;
    if (root.app !== APP_TAG || root.encrypted !== true) return null;
    const version = Number(root.envelope);
    if (!Number.isInteger(version) || version < 1 || version > ENVELOPE_VERSION) return null;
    if (root.kdf !== KDF || root.cipher !== CIPHER_NAME) return null;

    const iterations = Number(root.iterations);
    if (!Number.isInteger(iterations) || iterations < 1 || iterations > MAX_DECRYPT_ITERATIONS) {
      return null;
    }

    const salt = base64ToBytes(String(root.salt || ''));
    const iv = base64ToBytes(String(root.iv || ''));
    const data = base64ToBytes(String(root.data || ''));

    const key = await deriveKey(passphrase, salt, iterations, ['decrypt']);
    const ptBuffer = await crypto.subtle.decrypt(
      {
        name: 'AES-GCM',
        iv: toArrayBuffer(iv),
        additionalData: toArrayBuffer(AAD_BYTES),
        tagLength: 128,
      },
      key,
      toArrayBuffer(data)
    );

    return new TextDecoder().decode(ptBuffer);
  } catch {
    return null;
  }
}

/**
 * Bangkitkan PIN acak 8 digit dengan Web Crypto (L6: seluruh digit 0-9 acak merata).
 */
export function generateSecurePin(length = 8): string {
  const bytes = crypto.getRandomValues(new Uint8Array(length));
  let pin = '';
  for (let i = 0; i < length; i++) {
    pin += String(bytes[i] % 10);
  }
  return pin;
}

export function generateRecoveryKey(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(18));
  return bytesToBase64(bytes);
}

/**
 * Port dari PinAttemptLimiter.kt — pembatas percobaan PIN join di sisi klien.
 */
export const PinAttemptLimiter = {
  MAX_ATTEMPTS: 5,
  WINDOW_MS: 2 * 60 * 1000,
  LOCKOUT_MS: 60 * 1000,

  lockoutEndsAt(attemptTimesMs: number[], now: number): number | null {
    const recent = attemptTimesMs.filter((t) => t >= now - this.WINDOW_MS && t <= now);
    if (recent.length < this.MAX_ATTEMPTS) return null;
    const thresholdReachedAt = Math.max(
      ...recent.sort((a, b) => b - a).slice(0, this.MAX_ATTEMPTS)
    );
    const endsAt = thresholdReachedAt + this.LOCKOUT_MS;
    return endsAt <= now ? null : endsAt;
  },

  remainingLockSeconds(attemptTimesMs: number[], now: number): number {
    const endsAt = this.lockoutEndsAt(attemptTimesMs, now);
    if (endsAt === null) return 0;
    return Math.ceil((endsAt - now) / 1000);
  },
};
