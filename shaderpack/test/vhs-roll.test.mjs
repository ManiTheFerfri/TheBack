import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const vhsPath = path.resolve(__dirname, '..', 'shaders', 'lib', 'vhs.glsl');

function parseApplyCutsceneRollFormula(glslSource) {
  const fnMatch = glslSource.match(/vec2\s+applyCutsceneRoll\s*\([^)]*\)\s*\{([\s\S]*?)\}/);
  assert.ok(fnMatch, 'Expected applyCutsceneRoll function in vhs.glsl');
  const body = fnMatch[1];
  const rMatch = body.match(/vec2\s+r\s*=\s*vec2\s*\(([^,]+),\s*([^)]+)\)\s*;/);
  assert.ok(rMatch, 'Expected vec2 r = vec2(rx, ry); inside applyCutsceneRoll');
  return {
    body,
    rxExpr: rMatch[1].trim(),
    ryExpr: rMatch[2].trim(),
  };
}

function evalGlslVec2Expr(expr, p, c, s) {
  const sanitized = expr
    .replace(/\bp\.x\b/g, `(${p.x})`)
    .replace(/\bp\.y\b/g, `(${p.y})`)
    .replace(/\bc\b/g, `(${c})`)
    .replace(/\bs\b/g, `(${s})`);
  assert.match(sanitized, /^[\d\s.+\-*/()eE]+$/, `Unexpected token in GLSL expression: ${expr}`);
  return Function(`"use strict"; return (${sanitized});`)();
}

function evalApplyCutsceneRoll(glslSource, uv, rollRad, aspect) {
  const { rxExpr, ryExpr } = parseApplyCutsceneRollFormula(glslSource);
  const c = Math.cos(rollRad);
  const s = Math.sin(rollRad);
  const zoom = 1.0 / Math.max(Math.abs(c) + Math.abs(s) * aspect, Math.abs(c) + Math.abs(s) / aspect);
  const p = {
    x: (uv.x - 0.5) * aspect * zoom,
    y: (uv.y - 0.5) * 1.0 * zoom,
  };
  const r = {
    x: evalGlslVec2Expr(rxExpr, p, c, s),
    y: evalGlslVec2Expr(ryExpr, p, c, s),
  };
  return {
    sampleUv: {
      x: Math.min(0.999, Math.max(0.001, r.x / aspect + 0.5)),
      y: Math.min(0.999, Math.max(0.001, r.y / 1.0 + 0.5)),
    },
    r,
  };
}

test('applyCutsceneRoll uses inverse 2D rotation R(-rollRad) matching upstream GameRendererMixin', () => {
  const source = fs.readFileSync(vhsPath, 'utf8');
  const { rxExpr, ryExpr } = parseApplyCutsceneRollFormula(source);

  assert.equal(rxExpr.replace(/\s+/g, ''), 'p.x*c+p.y*s', 'x component must be inverse rotation p.x * c + p.y * s');
  assert.equal(ryExpr.replace(/\s+/g, ''), '-p.x*s+p.y*c', 'y component must be inverse rotation -p.x * s + p.y * c');

  // Phase 3 lying-on-side title card: upstream (rotX=83, rotY=5, cameraRotZ=100)
  // yields rollDeg = -82.89 deg where world UP (ceiling) is on the RIGHT (+X) of the screen.
  // Therefore, an output pixel on the RIGHT side of the screen (u > 0.5, v = 0.5) must sample
  // colortex0 near the TOP (sampleUv.y > 0.5, ceiling), NOT the bottom (carpet).
  const rollRad = (-82.89 * Math.PI) / 180;
  const rightPixel = evalApplyCutsceneRoll(source, { x: 0.9, y: 0.5 }, rollRad, 16 / 9);
  assert.ok(
    rightPixel.sampleUv.y > 0.7,
    `Expected RIGHT screen pixel to sample ceiling (y > 0.7), got ${rightPixel.sampleUv.y.toFixed(4)}`
  );

  const leftPixel = evalApplyCutsceneRoll(source, { x: 0.1, y: 0.5 }, rollRad, 16 / 9);
  assert.ok(
    leftPixel.sampleUv.y < 0.3,
    `Expected LEFT screen pixel to sample carpet (y < 0.3), got ${leftPixel.sampleUv.y.toFixed(4)}`
  );

  // Identity check at rollRad = 0
  const identity = evalApplyCutsceneRoll(source, { x: 0.75, y: 0.25 }, 0, 16 / 9);
  assert.ok(Math.abs(identity.sampleUv.x - 0.75) < 1e-6);
  assert.ok(Math.abs(identity.sampleUv.y - 0.25) < 1e-6);
});
