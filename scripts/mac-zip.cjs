'use strict';

/**
 * 纯 Node 的 zip 读写，用来在 Windows 上组装 macOS 的 .app 包。
 *
 * 为什么不能直接用 `7z a -tzip`：
 *   electron 的 darwin 包里 framework 用符号链接（Versions/Current → A 等）。
 *   Windows 上 fs.symlinkSync 会报 EPERM，7-Zip 解压时会把链接降级成普通文件，
 *   打包出来的 .app 结构就坏了（framework 找不到二进制，一启动就崩）。
 *
 * 这里的做法是「不改内容只改结构」：
 *   - 已有条目按原始压缩数据搬运（不重新压缩，快且不失真），只重写文件名；
 *   - 符号链接条目原样搬（extAttr 里的 mode 120755 + 内容为目标路径），
 *     这样 macOS 解压时会把它们正确还原成链接；
 *   - 新条目用 zlib 压缩，自己算 CRC32。
 */

const fs = require('node:fs');
const zlib = require('node:zlib');

// ---------------------------------------------------------------- CRC32

const CRC_TABLE = new Int32Array(256);
for (let i = 0; i < 256; i += 1) {
  let c = i;
  for (let k = 0; k < 8; k += 1) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  CRC_TABLE[i] = c;
}

function crc32(buf) {
  let c = -1;
  for (let i = 0; i < buf.length; i += 1) c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ -1) >>> 0;
}

// ---------------------------------------------------------------- 常量

const SIG_LOCAL = 0x04034b50;
const SIG_CENTRAL = 0x02014b50;
const SIG_EOCD = 0x06054b50;

const MADE_BY_UNIX = 0x31e; // (3 << 8) | 30  → version made by: UNIX / spec 3.0
const NEED_VERSION = 20;

/** 固定的 DOS 时间戳，保证多次打包结果稳定（2024-01-01 00:00） */
const DOS_TIME = 0;
const DOS_DATE = ((2024 - 1980) << 9) | (1 << 5) | 1;

const MODE_FILE = 0o100644;
const MODE_EXEC = 0o100755;
const MODE_DIR = 0o040755;
const MODE_LINK = 0o120755;

// 文件类型位（st_mode 高 4 位）
const TYPE_MASK = 0o170000;
const TYPE_FILE = 0o100000;
const TYPE_DIR = 0o040000;
const TYPE_LINK = 0o120000;

// ---------------------------------------------------------------- 读取

function findEocd(buf) {
  const min = Math.max(0, buf.length - 0xffff - 22);
  for (let i = buf.length - 22; i >= min; i -= 1) {
    if (buf.readUInt32LE(i) === SIG_EOCD) return i;
  }
  throw new Error('不是有效的 zip：找不到 EOCD');
}

/**
 * 读 zip。返回条目数组，每个条目保留压缩后的原始数据，便于原样搬运。
 * @param {string} file
 */
function readZip(file) {
  const buf = fs.readFileSync(file);
  const eocd = findEocd(buf);
  const count = buf.readUInt16LE(eocd + 10);
  const cdSize = buf.readUInt32LE(eocd + 12);
  const cdOff = buf.readUInt32LE(eocd + 16);

  if (count === 0xffff || cdOff === 0xffffffff || cdSize === 0xffffffff) {
    throw new Error('不支持 zip64：' + file);
  }

  const entries = [];
  let p = cdOff;
  for (let i = 0; i < count; i += 1) {
    if (buf.readUInt32LE(p) !== SIG_CENTRAL) throw new Error(`中央目录损坏（第 ${i} 项，偏移 ${p}）`);
    const madeBy = buf.readUInt16LE(p + 4);
    const need = buf.readUInt16LE(p + 6);
    const flags = buf.readUInt16LE(p + 8);
    const method = buf.readUInt16LE(p + 10);
    const time = buf.readUInt16LE(p + 12);
    const date = buf.readUInt16LE(p + 14);
    const crc = buf.readUInt32LE(p + 16);
    const csize = buf.readUInt32LE(p + 20);
    const usize = buf.readUInt32LE(p + 24);
    const nameLen = buf.readUInt16LE(p + 28);
    const extraLen = buf.readUInt16LE(p + 30);
    const commentLen = buf.readUInt16LE(p + 32);
    const extAttr = buf.readUInt32LE(p + 38);
    const lho = buf.readUInt32LE(p + 42);
    const name = buf.toString('utf8', p + 46, p + 46 + nameLen);

    if (flags & 0x0008) throw new Error('不支持带 data descriptor 的条目：' + name);
    if (buf.readUInt32LE(lho) !== SIG_LOCAL) throw new Error('local header 损坏：' + name);

    const lNameLen = buf.readUInt16LE(lho + 26);
    const lExtraLen = buf.readUInt16LE(lho + 28);
    const dataStart = lho + 30 + lNameLen + lExtraLen;
    const data = buf.subarray(dataStart, dataStart + csize);

    const mode = (extAttr >>> 16) & 0xffff;
    const type = mode & TYPE_MASK;
    entries.push({
      name,
      madeBy,
      need,
      method,
      time,
      date,
      crc,
      csize,
      usize,
      extAttr,
      mode,
      isDir: name.endsWith('/'),
      isSymlink: type === TYPE_LINK,
      isExec: type === TYPE_FILE && (mode & 0o111) !== 0,
      data
    });

    p += 46 + nameLen + extraLen + commentLen;
  }
  return entries;
}

/** 取条目的真实内容（解压） */
function entryData(entry) {
  if (entry.method === 0) return Buffer.from(entry.data);
  if (entry.method === 8) return zlib.inflateRawSync(entry.data);
  throw new Error(`不支持的压缩方式 ${entry.method}：${entry.name}`);
}

// ---------------------------------------------------------------- 写入

function u16(n) {
  const b = Buffer.allocUnsafe(2);
  b.writeUInt16LE(n);
  return b;
}

function u32(n) {
  const b = Buffer.allocUnsafe(4);
  b.writeUInt32LE(n >>> 0);
  return b;
}

/**
 * 把一批条目写成 zip。
 * 每个条目需要：name、数据（raw 压缩后的或未压缩的）、method、crc、csize、usize、mode。
 * 目录条目数据为空。
 */
function writeZip(file, entries) {
  const chunks = [];
  const central = [];
  let offset = 0;

  for (const e of entries) {
    const nameBuf = Buffer.from(e.name, 'utf8');
    const flags = /[^\x00-\x7f]/.test(e.name) ? 0x0800 : 0;
    const method = e.method || 0;
    const data = e.data || Buffer.alloc(0);
    const crc = e.crc === undefined ? crc32(data) : e.crc;
    const csize = e.csize === undefined ? data.length : e.csize;
    const usize = e.usize === undefined ? data.length : e.usize;
    const mode = e.mode || (e.name.endsWith('/') ? MODE_DIR : MODE_FILE);
    const extAttr = (mode & 0xffff) << 16;
    const time = e.time === undefined ? DOS_TIME : e.time;
    const date = e.date === undefined ? DOS_DATE : e.date;

    const local = Buffer.concat([
      u32(SIG_LOCAL),
      u16(NEED_VERSION),
      u16(flags),
      u16(method),
      u16(time),
      u16(date),
      u32(crc),
      u32(csize),
      u32(usize),
      u16(nameBuf.length),
      u16(0),
      nameBuf
    ]);

    chunks.push(local, data);

    central.push(
      Buffer.concat([
        u32(SIG_CENTRAL),
        u16(e.madeBy || MADE_BY_UNIX),
        u16(NEED_VERSION),
        u16(flags),
        u16(method),
        u16(time),
        u16(date),
        u32(crc),
        u32(csize),
        u32(usize),
        u16(nameBuf.length),
        u16(0),
        u16(0),
        u16(0),
        u16(0),
        u32(extAttr),
        u32(offset),
        nameBuf
      ])
    );

    offset += local.length + data.length;
    if (offset > 0xffffffff) throw new Error('产物超过 4GB，需要 zip64');
  }

  const cdBuf = Buffer.concat(central);
  const eocd = Buffer.concat([
    u32(SIG_EOCD),
    u16(0),
    u16(0),
    u16(entries.length),
    u16(entries.length),
    u32(cdBuf.length),
    u32(offset),
    u16(0)
  ]);

  fs.writeFileSync(file, Buffer.concat([...chunks, cdBuf, eocd]));
}

// ---------------------------------------------------------------- 便捷构造

/** 未压缩的目录条目 */
function dirEntry(name, mode = MODE_DIR) {
  return {
    name: name.endsWith('/') ? name : name + '/',
    method: 0,
    data: Buffer.alloc(0),
    crc: 0,
    csize: 0,
    usize: 0,
    mode
  };
}

/**
 * 由 Buffer 造条目。默认 deflate，但压缩后反而变大时退回 store。
 * @param {string} name
 * @param {Buffer} buf
 * @param {number} [mode]
 */
function bufferEntry(name, buf, mode = MODE_FILE) {
  const crc = crc32(buf);
  const deflated = zlib.deflateRawSync(buf, { level: 6 });
  if (deflated.length < buf.length) {
    return { name, method: 8, data: deflated, crc, csize: deflated.length, usize: buf.length, mode };
  }
  return { name, method: 0, data: buf, crc, csize: buf.length, usize: buf.length, mode };
}

/** 由磁盘文件造条目 */
function fileEntry(name, absPath, mode = MODE_FILE) {
  return bufferEntry(name, fs.readFileSync(absPath), mode);
}

/** 符号链接条目（内容是目标路径文本） */
function symlinkEntry(name, target) {
  const buf = Buffer.from(target, 'utf8');
  return {
    name,
    method: 0,
    data: buf,
    crc: crc32(buf),
    csize: buf.length,
    usize: buf.length,
    mode: MODE_LINK
  };
}

// ---------------------------------------------------------------- 校验

/** 读回 zip 做结构自检，返回统计信息 */
function inspect(file) {
  const entries = readZip(file);
  const stats = {
    total: entries.length,
    files: 0,
    dirs: 0,
    symlinks: 0,
    bytes: 0,
    uncompressed: 0
  };
  for (const e of entries) {
    if (e.isDir) stats.dirs += 1;
    else if (e.isSymlink) stats.symlinks += 1;
    else stats.files += 1;
    stats.bytes += e.csize;
    stats.uncompressed += e.usize;
  }
  return { entries, stats };
}

module.exports = {
  crc32,
  readZip,
  writeZip,
  entryData,
  inspect,
  dirEntry,
  bufferEntry,
  fileEntry,
  symlinkEntry,
  MODE_FILE,
  MODE_EXEC,
  MODE_DIR,
  MODE_LINK
};
