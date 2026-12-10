import { copyFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const require = createRequire(new URL('../buildcut/campus-locator/package.json', import.meta.url));
const { build } = require('esbuild');
const target = new URL('../app/src/main/assets/classroom/', import.meta.url);

await build({
    entryPoints: [fileURLToPath(new URL('classroom-map-web.mjs', import.meta.url))],
    outfile: fileURLToPath(new URL('map.js', target)),
    nodePaths: [fileURLToPath(new URL('../buildcut/campus-locator/node_modules/', import.meta.url))],
    bundle: true,
    minify: true,
    legalComments: 'inline',
});
copyFileSync(new URL('LICENSE', new URL('../buildcut/campus-locator/node_modules/three/', import.meta.url)), new URL('THREE-LICENSE.txt', target));
for (const file of ['ground.jpg', 'ground-sat.jpg']) {
    copyFileSync(new URL(`../buildcut/campus-locator/src/assets/${file}`, import.meta.url), new URL(file, target));
}
