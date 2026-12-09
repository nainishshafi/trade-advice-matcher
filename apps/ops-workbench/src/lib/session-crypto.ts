/**
 * Edge-compatible AES-256-GCM session unsealer using Web Crypto (`crypto.subtle`)
 * so Next.js Middleware can verify sealed session cookies without `node:crypto`.
 */

function base64UrlToUint8Array(input: string): Uint8Array {
  const padded = input.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((input.length + 3) % 4);
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

async function getEdgeSessionKey(): Promise<CryptoKey | null> {
  const secret = process.env.WORKBENCH_SESSION_SECRET;
  if (!secret && process.env.NODE_ENV === "production") {
    return null;
  }
  const rawSecret = new TextEncoder().encode(secret || "dev-ops-workbench-ephemeral-key");
  const hashBuffer = await crypto.subtle.digest("SHA-256", rawSecret);
  return crypto.subtle.importKey("raw", hashBuffer, { name: "AES-GCM" }, false, ["decrypt"]);
}

export async function unsealSessionPayloadEdge<T>(sealed: string | undefined): Promise<T | null> {
  if (!sealed) return null;
  try {
    const raw = base64UrlToUint8Array(sealed);
    if (raw.length < 28) return null;

    const iv = raw.subarray(0, 12);
    const tag = raw.subarray(12, 28);
    const ciphertext = raw.subarray(28);

    // Web Crypto AES-GCM expects ciphertext || authTag
    const combined = new Uint8Array(ciphertext.length + tag.length);
    combined.set(ciphertext, 0);
    combined.set(tag, ciphertext.length);

    const key = await getEdgeSessionKey();
    if (!key) return null;

    const decrypted = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv, tagLength: 128 },
      key,
      combined,
    );
    return JSON.parse(new TextDecoder().decode(decrypted)) as T;
  } catch {
    return null;
  }
}
