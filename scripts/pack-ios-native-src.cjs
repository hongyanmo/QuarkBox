'use strict';

/**
 * 打包 QuarkBox iOS / iPadOS 原生 SwiftUI 客户端纯净源码归档
 * 用法：node scripts/pack-ios-native-src.cjs
 */

const fs = require('node:fs');
const path = require('node:path');
const { execFileSync } = require('node:child_process');

const ROOT = path.join(__dirname, '..');
const IOS_DIR = path.join(ROOT, 'ios');
const OUT_ROOT = path.join(ROOT, 'release');
const VERSION = '2.0.0';

function collectFiles(dir, relPrefix = '') {
  const out = [];
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    if (e.name === 'build' || e.name === '.build' || e.name.endsWith('.xcodeproj') || e.name === '.DS_Store') continue;
    const full = path.join(dir, e.name);
    const rel = relPrefix ? `${relPrefix}/${e.name}` : e.name;
    if (e.isDirectory()) out.push(...collectFiles(full, rel));
    else out.push({ full, rel });
  }
  return out;
}

function main() {
  fs.mkdirSync(OUT_ROOT, { recursive: true });
  const zipPath = path.join(OUT_ROOT, `QuarkBox-${VERSION}-ios-native-src.zip`);
  if (fs.existsSync(zipPath)) fs.unlinkSync(zipPath);

  const stage = path.join(ROOT, '.tmp', 'ios-src-stage-' + Date.now());
  const stageInner = path.join(stage, `QuarkBox-iOS-${VERSION}`);
  fs.mkdirSync(stageInner, { recursive: true });

  const files = collectFiles(IOS_DIR);
  for (const f of files) {
    const dest = path.join(stageInner, f.rel);
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    fs.copyFileSync(f.full, dest);
  }

  try {
    execFileSync(
      'powershell',
      [
        '-NoProfile',
        '-Command',
        `Compress-Archive -Path '${stageInner}' -DestinationPath '${zipPath}' -Force`
      ],
      { stdio: 'inherit' }
    );
  } finally {
    fs.rmSync(stage, { recursive: true, force: true });
  }

  const sizeKb = (fs.statSync(zipPath).size / 1024).toFixed(1);
  console.log(`[pack-ios-native-src] 打包完成：${zipPath} (${sizeKb} KB, ${files.length} 个条目)`);
}

main();
