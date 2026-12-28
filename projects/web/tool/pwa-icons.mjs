#!/usr/bin/env node
// Regenerate the committed PWA icons from the Quicksilver mark.
// Requires the project's Playwright Chromium: npx playwright install chromium
import { chromium } from '@playwright/test';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const projectRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const iconsDir = path.join(projectRoot, 'resources', 'public', 'icons');
fs.mkdirSync(iconsDir, { recursive: true });

const mark = `
  <circle cx="28" cy="30" r="14" fill="none" stroke="#8CC7F5" stroke-width="6"/>
  <path d="M42 44 53 55" stroke="#8CC7F5" stroke-width="6" stroke-linecap="round"/>
`;
const roundedSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><rect width="64" height="64" rx="14" fill="#151C29"/>${mark}</svg>`;
const squareSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><rect width="64" height="64" fill="#151C29"/>${mark}</svg>`;

const browser = await chromium.launch();
try {
  for (const [file, size, svg] of [
    ['icon-192.png', 192, roundedSvg],
    ['icon-512.png', 512, roundedSvg],
    ['icon-maskable-512.png', 512, squareSvg],
    ['apple-touch-icon.png', 180, squareSvg],
  ]) {
    const page = await browser.newPage({ viewport: { width: size, height: size } });
    await page.setContent(`<style>html,body{margin:0;background:transparent}svg{display:block;width:${size}px;height:${size}px}</style>${svg}`);
    await page.screenshot({ path: path.join(iconsDir, file), omitBackground: true });
    await page.close();
    console.log('generated', file, `${size}x${size}`);
  }
} finally {
  await browser.close();
}
