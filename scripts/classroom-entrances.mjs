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

function plaque(parent, text, x, y, z, width, height) {
    if (!text) return;
    const canvas = document.createElement('canvas');
    canvas.width = 768;
    canvas.height = 96;
    const ctx = canvas.getContext('2d');
    ctx.fillStyle = '#593529';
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

const limestone = 0xf3dfb9;
const rose = 0xb08070;
const trim = 0x835631;

function teachingEntrance(parent, dark, school) {
    const gate = new THREE.Group();
    // A-1 南翼中轴与最外侧墙面，坐标来自手机端教学楼轮廓。
    gate.position.set(520.5, 0, 500.5);
    parent.add(gate);
    const { place, box, finish } = masonry(gate, dark);
    const lower = new THREE.Color(dark ? 0xc67632 : 0x1d3543);
    const upper = new THREE.Color(dark ? 0xffefbb : 0x8bb1c7);
    const glass = (tint, y) => tint.lerpColors(lower, upper, (y - 1) / 11.5);
    box(rose, 0, 7, -1.55, 15.8, 14, 3.6);
    for (let i = 0; i < 5; i++) {
        const height = 1 - i * .2;
        box(limestone, 0, height / 2, i ? 3.87 + i * .86 : 2.15, 17 + i * .48, height, i ? .86 : 4.3);
    }
    // 门扇与扇形高窗共用圆心，放射窗棂止于拱券内沿。
    const radius = 5;
    const spring = 7.5;
    box(glass, 0, 4.25, .34, 10, 6.5, .16);
    place(new THREE.CircleGeometry(radius, 32, 0, Math.PI), glass, 0, spring, .42);
    place(new THREE.RingGeometry(radius, 5.95, 32, 1, 0, Math.PI), limestone, 0, spring, .63);
    for (let i = -3; i <= 3; i++) {
        const angle = i * Math.PI / 8;
        const bar = new THREE.BoxGeometry(.105, radius, .12).rotateZ(-angle);
        place(bar, trim, Math.sin(angle) * 2.5, spring + Math.cos(angle) * 2.5, .52);
    }
    for (const x of [-3.3, -1.65, 0, 1.65, 3.3]) box(trim, x, 4.25, .53, .15, 6.5, .2);
    for (const y of [4.5, 6, spring]) box(trim, 0, y, .54, 10, .16, .2);
    for (const side of [-1, 1]) {
        box(limestone, side * 5.47, 4.25, .44, .95, 6.5, .38);
        box(trim, side * .83, 2.72, .6, 1.58, 3.44, .15);
        box(glass, side * .83, 3.08, .69, 1.22, 2.22, .06);
        box(0xf6ca70, side * .25, 2.46, .77, .075, .76, .12);
        const x = side * 6.95;
        box(limestone, x, 1.52, 2.55, 1.8, 1.04, 1.8);
        place(new THREE.CylinderGeometry(.55, .72, 11.1, 16), limestone, x, 7.55, 2.55);
        box(limestone, x, 13.32, 2.55, 1.8, .48, 1.8);
        for (const y of [2.1, 12.96]) box(rose, x, y, 2.55, 1.56, .18, 1.56);

        // 两侧塔冠在鸟瞰时勾出入口的轮廓。
        const tower = side * 13.5;
        const roof = side < 0 ? 26.35 : 30.5;
        box(limestone, tower, roof + .3, -6.25, 11.6, .6, 15);
        place(new THREE.CylinderGeometry(3.8, 4, 1.45, 16), rose, tower, roof + 1.3, -6.25);
        const dome = new THREE.SphereGeometry(3.85, 20, 8, 0, Math.PI * 2, 0, Math.PI / 2);
        place(dome, 0x53697a, tower, roof + 2, -6.25);
        place(new THREE.ConeGeometry(.32, 2.4, 8), trim, tower, roof + 6.9, -6.25);
    }
    box(limestone, 0, 13, .69, 1.15, 1.6, .5);
    box(limestone, 0, 14.55, .35, 16.6, 2, 6.9);
    box(rose, 0, 15.7, .35, 17.4, .34, 7.4);
    box(limestone, 0, 16, .35, 18, .32, 7.7);
    plaque(gate, school, 0, 14.55, 3.84, 13.8, 1.78);
    finish();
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
