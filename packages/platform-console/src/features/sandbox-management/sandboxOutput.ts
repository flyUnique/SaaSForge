export function decodeSandboxBytes(encoded: string): Uint8Array {
  return Uint8Array.from(atob(encoded), (character) => character.charCodeAt(0));
}

export function encodeSandboxText(value: string): string {
  return encodeSandboxBytes(new TextEncoder().encode(value));
}

export function encodeSandboxBytes(bytes: Uint8Array): string {
  let binary = '';
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary);
}

export function createSandboxOutputDecoder() {
  let stdout = new TextDecoder();
  let stderr = new TextDecoder();
  return {
    read(chunk: {
      stdoutBase64: string;
      stderrBase64: string;
      eof: boolean;
      gap: boolean;
    }) {
      if (chunk.gap) {
        stdout = new TextDecoder();
        stderr = new TextDecoder();
      }
      return {
        stdout: stdout.decode(decodeSandboxBytes(chunk.stdoutBase64), {
          stream: !chunk.eof
        }),
        stderr: stderr.decode(decodeSandboxBytes(chunk.stderrBase64), {
          stream: !chunk.eof
        })
      };
    }
  };
}
