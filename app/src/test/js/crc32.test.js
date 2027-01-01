const fs = require('fs');
const path = require('path');
const vm = require('vm');

const source = path.resolve(__dirname, '../../main/assets/web/crc32.js');
vm.runInThisContext(fs.readFileSync(source, 'utf8'));

const vectors = [
  ['', '00000000'],
  ['123456789', 'cbf43926'],
  ['hello', '3610a686'],
  ['The quick brown fox jumps over the lazy dog', '414fa339'],
];

for (const [text, expected] of vectors) {
  const actual = crc32Hex(new TextEncoder().encode(text));
  if (actual !== expected) {
    throw new Error(`${JSON.stringify(text)}: ${actual} != ${expected}`);
  }
  console.log(`${JSON.stringify(text)} -> ${actual}`);
}
