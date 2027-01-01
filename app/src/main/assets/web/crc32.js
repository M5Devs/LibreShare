/*
 * Table-driven IEEE 802.3 CRC32 (same polynomial and hex output as shara-core).
 * No external dependencies; works offline.
 */
(function (root) {
  const TABLE = (function () {
    const table = new Uint32Array(256);
    for (let n = 0; n < 256; n++) {
      let c = n;
      for (let k = 0; k < 8; k++) {
        c = (c & 1) ? (0xEDB88320 ^ (c >>> 1)) : (c >>> 1);
      }
      table[n] = c >>> 0;
    }
    return table;
  })();

  function crc32Hex(bytes) {
    if (!bytes || !bytes.length) return '00000000';
    let crc = 0xFFFFFFFF;
    for (let i = 0; i < bytes.length; i++) {
      crc = TABLE[(crc ^ bytes[i]) & 0xFF] ^ (crc >>> 8);
    }
    return ((crc ^ 0xFFFFFFFF) >>> 0).toString(16).padStart(8, '0');
  }

  root.crc32Hex = crc32Hex;
})(typeof window !== 'undefined' ? window : globalThis);
