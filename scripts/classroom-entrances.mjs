import * as THREE from 'three';
import { mergeGeometries } from 'three/addons/utils/BufferGeometryUtils.js';

// 门楼的线脚、窗棂和台阶都固定不动，用顶点色合成一批，避免逐件提交绘制。
function masonry(parent, dark) {
    const parts = [];
    function place(geometry, color, x, y, z) {
        const piece = geometry.index ? geometry.toNonIndexed() : geometry;
        piece.deleteAttribute('uv');
        piece.translate(x, y, z);
        const tint = new THREE.Color();
        const rgb = new Float32Array(piece.attributes.position.count * 3);
        for (let i = 0; i < rgb.length; i += 3) {
            if (typeof color === 'function') color(tint, piece.attributes.position.getY(i / 3));
            else tint.set(color);
            tint.toArray(rgb, i);
        }
        piece.setAttribute('color', new THREE.BufferAttribute(rgb, 3));
        parts.push(piece);
    }
    function box(color, x, y, z, width, height, depth) {
        place(new THREE.BoxGeometry(width, height, depth), color, x, y, z);
    }
    function finish() {
        const material = new THREE.MeshLambertMaterial({ vertexColors: true, color: dark ? 0xa5b4ce : 0xffffff });
        parent.add(new THREE.Mesh(mergeGeometries(parts), material));
        parts.forEach(part => part.dispose());
    }
    return { place, box, finish };
}

function plaque(parent, text, x, y, z, width, height, background = '#593529') {
    if (!text) return;
    const canvas = document.createElement('canvas');
    canvas.width = 768;
    canvas.height = 96;
    const ctx = canvas.getContext('2d');
    ctx.fillStyle = background;
    ctx.fillRect(0, 0, 768, 96);
    ctx.strokeStyle = '#d4ab65';
    ctx.lineWidth = 3;
    ctx.strokeRect(5, 5, 758, 86);
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    ctx.font = 'bold 62px serif';
    ctx.fillStyle = '#ffe5a0';
    ctx.fillText(text, 384, 51, 720);
    const map = new THREE.CanvasTexture(canvas);
    map.colorSpace = THREE.SRGBColorSpace;
    const sign = new THREE.Mesh(new THREE.PlaneGeometry(width, height), new THREE.MeshBasicMaterial({ map }));
    sign.position.set(x, y, z);
    parent.add(sign);
}

const limestone = 0xf4e3c3;
const rose = 0xb98f80;
const trim = 0x674326;
export const entranceX = 520.5;
export const entranceZ = 505.5;

// 南立面单独按 FSVC999 的门楼、翼楼和三对塔楼组织，只用于外观，不改变室内楼层。
const towers = [
    { offset: 13.7, width: 13.4, depth: 21.5, front: -2.9, floors: 7 },
    { offset: 35, width: 12.2, depth: 16.8, front: -5.8, floors: 6 },
    { offset: 77, width: 19.6, depth: 18, front: -3.5, floors: 7 },
];
const towerHeight = floors => 5.6 + (floors - 1) * 3.8;

export function teachingExterior(building) {
    const blocks = building.blocks.filter(block => !block.poly.every(([, z]) => z >= 468.5));
    function volume(x, front, width, depth, floors, h) {
        const west = entranceX + x - width / 2;
        const east = west + width;
        const south = entranceZ + front;
        const north = south - depth;
        blocks.push({
            poly: [[west, north], [east, north], [east, south], [west, south]],
            holes: [], y0: 0, floors, h,
        });
    }
    volume(0, -8.5, 165, 28.5, 5, 22.2);
    volume(0, 0, 14, 21, 6, towerHeight(6));
    for (const { offset, width, depth, front, floors } of towers) {
        for (const side of [-1, 1]) volume(offset * side, front, width, depth, floors, towerHeight(floors));
    }
    return { ...building, blocks };
}

function towerCrown(masonry, tower, side) {
    const { place, box } = masonry;
    const { offset, width, depth, front, floors } = tower;
    const x = side * offset, y = towerHeight(floors), z = front - depth / 2;
    box(limestone, x, y + .48, z, width + .38, 1.1, depth + .38);
    box(0xd5bb91, x, y - .55, z, width + .85, .44, depth + .85);
    for (const dir of [-1, 1]) {
        const nx = Math.round(width / 2.65), nz = Math.round(depth / 2.65);
        for (let i = 0; i <= nx; i++) {
            box(limestone, x + (i / nx - .5) * width, y + 1.82, z + dir * depth / 2, 1.3, 1.6, 1.3);
        }
        for (let i = 1; i < nz; i++) {
            box(limestone, x + dir * width / 2, y + 1.82, z + (i / nz - .5) * depth, 1.3, 1.6, 1.3);
        }
        box(limestone, x + dir * (width / 2 - .23), y / 2, front + .11, .54, y, .26);
    }
    place(new THREE.CylinderGeometry(1.6, 1.75, 3.4, 16), limestone, x, y + 2.7, z);
    const dome = new THREE.SphereGeometry(1.9, 18, 8, 0, Math.PI * 2, 0, Math.PI / 2);
    place(dome.scale(1, 1.15, 1), 0x986253, x, y + 4.4, z);
    place(new THREE.CylinderGeometry(.08, .1, 1.5, 6), trim, x, y + 7.26, z);
    place(new THREE.SphereGeometry(.24, 8, 6), 0xe3b345, x, y + 8.1, z);
}

function towerFlags(gate, stone) {
    const canvas = document.createElement('canvas');
    canvas.width = 300;
    canvas.height = 200;
    const ctx = canvas.getContext('2d');
    ctx.fillStyle = '#de2910';
    ctx.fillRect(0, 0, 300, 200);
    ctx.fillStyle = '#ffde00';
    for (const [x, y] of [[50, 50], [100, 20], [120, 40], [120, 70], [100, 90]]) {
        const angle = x === 50 ? -Math.PI / 2 : Math.atan2(50 - y, 50 - x);
        ctx.beginPath();
        for (let i = 0; i < 10; i++) {
            const r = (x === 50 ? 30 : 10) * (i % 2 ? .382 : 1);
            const a = angle + i * Math.PI / 5;
            ctx.lineTo(x + r * Math.cos(a), y + r * Math.sin(a));
        }
        ctx.fill();
    }
    const map = new THREE.CanvasTexture(canvas);
    map.colorSpace = THREE.SRGBColorSpace;
    const fabric = new THREE.MeshBasicMaterial({ map, side: THREE.DoubleSide });
    const tower = towers[0];
    const y = towerHeight(tower.floors) + 1;
    const z = tower.front - tower.depth / 2;
    const cloth = new THREE.PlaneGeometry(3.6, 2.4, 12, 1).translate(1.8, 0, 0);
    const vertices = cloth.attributes.position;
    for (let i = 0; i < vertices.count; i++) {
        const x = vertices.getX(i);
        vertices.setZ(i, .09 * x * Math.sin(x * 2.5));
    }
    for (const x of [-tower.offset, tower.offset]) {
        stone.place(new THREE.CylinderGeometry(.095, .12, 11, 8), 0xe4dac7, x, y + 5.5, z);
        const flag = new THREE.Mesh(cloth, fabric);
        flag.position.set(x + .1, y + 9.55, z);
        gate.add(flag);
    }
}

function entrancePlaza({ box }) {
    box(0xcfc6b6, 0, -.19, 8, 88, .34, 25);
    box(0xd7cebf, 0, -.18, 35, 34, .28, 29);
    for (const side of [-1, 1]) {
        box(0xb08268, side * 15.5, -.011, 25, .85, .022, 49);
        box(0x728b4d, side * 30.5, .02, 13, 22, .12, 11);
        box(0xa99e86, side * 30.5, .08, 19, 22.8, .2, .58);
        box(0x536f37, side * 30.5, .45, 17.5, 22, .9, 1.6);
    }
    for (let z = 8; z < 50; z += 4.5) box(0xaf9987, 0, -.012, z, 30, .024, .1);
}

// 两侧幕墙使用同一张渐变贴图，斜向高光与窗格一起缩小，避免远景闪烁。
function curtainWall(parent, dark) {
    const sheet = document.createElement('canvas');
    sheet.width = 512;
    sheet.height = 512;
    const ctx = sheet.getContext('2d');
    const glass = ctx.createLinearGradient(0, 0, 0, 512);
    glass.addColorStop(0, dark ? '#537396' : '#cee0e4');
    glass.addColorStop(.55, dark ? '#263e5b' : '#598bae');
    glass.addColorStop(1, dark ? '#172639' : '#28506d');
    ctx.fillStyle = glass;
    ctx.fillRect(0, 0, 512, 512);
    ctx.save();
    ctx.transform(1, 0, -.86, 1, 0, 0);
    ctx.fillStyle = '#ffffff29';
    for (const x of [100, 365, 680]) {
        ctx.fillRect(x, 0, 70, 512);
        ctx.fillRect(x + 79, 0, 12, 512);
    }
    ctx.restore();
    ctx.fillStyle = dark ? '#748192' : '#e3dac6';
    for (let x = 0; x < 512; x += 64) ctx.fillRect(x, 0, x % 256 ? 3 : 12, 512);
    for (let y = 0; y < 512; y += 96) ctx.fillRect(0, y, 512, y === 384 ? 13 : 3);
    const map = new THREE.CanvasTexture(sheet);
    map.colorSpace = THREE.SRGBColorSpace;
    map.wrapS = THREE.RepeatWrapping;
    const panels = [];
    for (const side of [-1, 1]) {
        for (const [start, end] of [[20.3, 29], [41, 67.3]]) {
            const panel = new THREE.PlaneGeometry(end - start, 21.8);
            const uv = panel.attributes.uv;
            for (let i = 0; i < uv.count; i++) uv.setX(i, uv.getX(i) * (end - start) / 18);
            panels.push(panel.translate(side * (start + end) / 2, 10.9, -8.38));
        }
    }
    parent.add(new THREE.Mesh(mergeGeometries(panels), new THREE.MeshBasicMaterial({ map })));
    panels.forEach(panel => panel.dispose());
}

function teachingEntrance(parent, dark, school) {
    const gate = new THREE.Group();
    gate.position.set(entranceX, 0, entranceZ);
    parent.add(gate);
    const stone = masonry(gate, dark);
    const { place, box } = stone;
    curtainWall(gate, dark);
    entrancePlaza(stone);
    towerFlags(gate, stone);
    for (const tower of towers) {
        towerCrown(stone, tower, -1);
        towerCrown(stone, tower, 1);
    }
    box(limestone, 0, 22.72, -9, 165, 1.1, 1.6);
    box(limestone, 0, 25.14, -10.5, 14.35, 1.1, 21.35);
    box(0xd9c399, 0, 24, -10.5, 14.8, .45, 21.75);
    const glass = dark ? 0xe4af6d : 0x362b27;
    box(glass, 0, 3.65, .19, 10, 7.3, .38);
    place(new THREE.CircleGeometry(5, 32, 0, Math.PI), glass, 0, 7.3, .38);
    place(new THREE.TorusGeometry(5.51, .55, 10, 36, Math.PI), rose, 0, 7.3, .59);
    for (const x of [-3.1, 0, 3.1]) {
        const height = 7.3 + Math.sqrt(25 - x * x);
        box(trim, x, height / 2, .49, .15, height, .19);
    }
    for (const y of [2.6, 5.2, 7.3, 8.7, 10.1]) {
        const width = 2 * Math.sqrt(25 - Math.max(0, y - 7.3) ** 2);
        box(trim, 0, y, .49, width, .13, .18);
    }
    for (const side of [-1, 1]) {
        box(rose, side * 5.5, 3.65, .53, 1.07, 7.3, 1.1);
        box(0x50341b, side * 1.12, 2.34, .6, 2.17, 3.36, .2);
        box(0xe0b365, side * .18, 2.5, .76, .07, .7, .1);
        const x = side * 7.15;
        box(limestone, x, .9, 2.1, 1.5, .75, 1.5);
        place(new THREE.CylinderGeometry(.5, .58, 11.32, 16), limestone, x, 6.92, 2.1);
        box(limestone, x, 12.87, 2.1, 1.45, .6, 1.45);
        place(new THREE.SphereGeometry(.29, 10, 6), 0xffde96, side * 6.34, 7.1, .92);
    }
    for (let i = 0; i < 4; i++) {
        const height = .22 * (4 - i);
        box(limestone, 0, height / 2, i ? 2.5 + i * .9 : 1.48, 17.2 - i * 1.05, height, i ? .9 : 2.96);
    }
    box(limestone, 0, 12.57, .78, 1.25, 1.9, 1.2);
    box(limestone, 0, 13.87, 1.28, 15.75, 1.42, 3.4);
    box(rose, 0, 13.23, 1.35, 15.24, .35, 3.5);
    plaque(gate, school, 0, 13.92, 3.06, 12.5, 1.28, '#a58476');
    plaque(gate, school, 0, 21.6, .45, 12.5, 1.6, '#ae7a29');
    stone.finish();
}

function southEntrance(parent, dark, school, motto) {
    const gate = new THREE.Group();
    // 南界沿斜向道路延伸，门墩整体朝路面旋转，校名石留在校内中轴上。
    gate.position.set(520.5, 0, 640);
    gate.rotation.y = -Math.atan2(22.4, 70.6);
    parent.add(gate);
    const { place, box, finish } = masonry(gate, dark);
    for (const side of [-1, 1]) {
        for (const x of [17 * side, 33 * side]) {
            box(rose, x, 3.8, 0, 2.7, 7.6, 2.7);
            box(limestone, x, .45, 0, 3.4, .9, 3.4);
            box(limestone, x, 7.85, 0, 3.35, .55, 3.35);
            place(new THREE.SphereGeometry(.62, 12, 8), 0xffdc94, x, 8.7, 0);
        }
        box(rose, side * 25, 1.86, 0, 13.3, 3.72, 1.25);
        box(limestone, side * 25, 3.92, 0, 13.3, .4, 1.55);
        plaque(gate, side < 0 ? school : motto, side * 25, 2.12, .66, 12.45, 1.58);
    }
    finish();
    const stone = new THREE.Group();
    stone.position.set(520.5, 0, 608);
    parent.add(stone);
    const slab = masonry(stone, dark);
    slab.box(limestone, 0, .25, 0, 12, .5, 3);
    slab.box(rose, 0, 1.85, 0, 11, 2.7, 1.8);
    slab.finish();
    plaque(stone, 'F S V C', 0, 1.85, .93, 8, 1.65);
}

export function addEntrances(teaching, campus, dark, params) {
    const school = params.get('school');
    teachingEntrance(teaching, dark, school);
    southEntrance(campus, dark, school, params.get('motto'));
}
