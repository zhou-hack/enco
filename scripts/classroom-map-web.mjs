import * as THREE from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { mergeGeometries } from 'three/addons/utils/BufferGeometryUtils.js';
import { addEntrances, entranceX, entranceZ, teachingExterior } from './classroom-entrances.mjs';

const canvas = document.querySelector('canvas');
const overview = document.getElementById('overview');
const levels = document.getElementById('levels');
const door = document.getElementById('door');
const floorButtons = document.getElementById('floors');
const roomLabel = document.getElementById('room');
const status = document.getElementById('status');
const bridgeLabel = document.getElementById('bridge');
const mapLabels = document.getElementById('labels');
const imageryButton = document.getElementById('imagery');
const params = new URLSearchParams(location.search);
const gate = document.getElementById('gate');
gate.textContent = params.get('gate');
gate.hidden = !gate.textContent;
const room = params.get('room') ?? '';
const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
const dark = matchMedia('(prefers-color-scheme: dark)').matches;
const colors = dark
    ? { ground: 0x202630, house: 0x687688, teaching: 0x8395b2, floor: 0x607caf, line: 0xacc3ec, bridge: 0xffb45e }
    : { ground: 0xedf0eb, house: 0xb7bdbb, teaching: 0xa9b9d5, floor: 0xc7d6f2, line: 0x58719b, bridge: 0xd88631 };
const doorColor = 0xa83729;

function shapeFrom([outline, ...holes]) {
    function trace(path, points) {
        points.forEach(([east, south], index) => index ? path.lineTo(east, -south) : path.moveTo(east, -south));
        path.closePath();
        return path;
    }
    const shape = trace(new THREE.Shape(), outline);
    shape.holes = holes.map(points => trace(new THREE.Path(), points));
    return shape;
}

function addVolume(group, rings, base, height, color, edgeColor) {
    if (height <= 0) return;
    const geometry = new THREE.ExtrudeGeometry(shapeFrom(rings), { depth: height, bevelEnabled: false });
    geometry.rotateX(-Math.PI / 2);
    const mesh = new THREE.Mesh(geometry, new THREE.MeshLambertMaterial({ color }));
    mesh.position.y = base;
    const edge = new THREE.LineSegments(new THREE.EdgesGeometry(geometry), new THREE.LineBasicMaterial({ color: edgeColor }));
    mesh.add(edge);
    group.add(mesh);
}

// 一张贴图覆盖一个开间的全高，顶部留出纯色屋面。远处的窗格由 mipmap 合并。
function facadeTexture(style, floors, groundRatio) {
    const sheet = document.createElement('canvas');
    const roof = 32;
    const height = floors * 96;
    sheet.width = 128;
    sheet.height = height + roof;
    const ctx = sheet.getContext('2d');
    const teaching = style === 'teaching';
    const bridge = style === 'bridge';
    const arcade = style === 'arcade' || bridge;
    const stone = teaching ? '#f2e1bf' : arcade ? '#ecd4bc' : '#d8cbb6';
    const rect = (color, x, y, w, h) => {
        ctx.fillStyle = color;
        ctx.fillRect(x, y, w, h);
    };
    rect(bridge ? (dark ? '#ffb45e' : '#d88631') : teaching ? '#cfbfa6' : '#b5b2ac', 0, 0, 128, roof);
    const baseHeight = height * groundRatio;
    const upperHeight = (height - baseHeight) / Math.max(1, floors - 1);
    for (let level = 0; level < floors; level++) {
        const base = level === 0;
        const crown = level === floors - 1;
        const rowHeight = base ? baseHeight : upperHeight;
        ctx.save();
        ctx.translate(0, roof + (floors - 1 - level) * upperHeight);
        ctx.scale(1, rowHeight / 96);
        rect(bridge ? '#e29845' : base ? '#ac8776' : stone, 0, 0, 128, 96);
        for (let row = 0; row < 6; row++) {
            rect('#58392830', 0, row * 16, 128, 1);
            for (let x = row % 2 * 16; x < 128; x += 32) rect('#58392824', x, row * 16, 1, 16);
        }
        rect('#66473154', 5, 0, 3, 96);
        rect('#fff4d98c', 120, 0, 3, 96);
        if (teaching) {
            for (let row = 0; row < 6; row++) {
                const edge = (base ? 12 : 7) + row % 2 * 4;
                const shade = row % 2 ? '#6d4c3829' : '#fff8de66';
                rect(shade, 0, row * 16, edge, 15);
                rect(shade, 128 - edge, row * 16, edge, 15);
            }
        }

        const arch = base || (!teaching && crown) || arcade;
        const wide = base || arcade;
        const sill = base ? 96 : teaching ? 75 : 77;
        const top = teaching ? 16 : crown ? 19 : 14;
        const width = wide ? 72 : 34;
        if (dark && !bridge) rect('#14274894', 0, 0, 128, 96);
        for (const x of wide ? [28] : [23, 71]) {
            const lit = dark && (wide || (level + x) % 3 === 0);
            const glass = ctx.createLinearGradient(0, top, 0, sill);
            glass.addColorStop(0, lit ? '#ffe5a8' : dark ? '#506681' : '#93b5c8');
            glass.addColorStop(1, lit ? '#bd743a' : dark ? '#152238' : '#29465c');
            function opening(inset, fill) {
                const left = x + inset, right = x + width - inset, y = top + inset;
                ctx.fillStyle = fill;
                ctx.beginPath();
                ctx.moveTo(left, sill);
                if (arch) ctx.ellipse(x + width / 2, top + 18, width / 2 - inset, 18 - inset, 0, Math.PI, 2 * Math.PI);
                else ctx.lineTo(left, y);
                ctx.lineTo(right, arch ? top + 18 : y);
                ctx.lineTo(right, sill);
                ctx.fill();
            }
            opening(-4, dark ? '#9499a8' : '#fff0ce');
            opening(0, teaching && !base ? '#dccfaf' : '#594b41');
            opening(3, glass);
            const frame = teaching && !base ? '#eee0c6' : '#413e39';
            rect(frame, x + width / 2 - 1, top + 3, 2, sill - top - 3);
            if (teaching && base) rect('#ebdcbc', 59, 7, 10, 14);
            if (!teaching || !base) rect(frame, x, top + 19, width, 2);
            if (!base) {
                rect('#76583c88', x - 6, sill, width + 12, 6);
                rect(dark ? '#989ca9' : '#fff0ce', x - 6, sill, width + 12, 3);
            }
        }
        rect('#60452f99', 0, 0, 128, crown ? 12 : 6);
        rect(dark ? '#abadb8' : '#fff1cd', 0, 0, 128, crown ? 7 : 3);
        ctx.restore();
    }
    const map = new THREE.CanvasTexture(sheet);
    map.colorSpace = THREE.SRGBColorSpace;
    map.wrapS = THREE.RepeatWrapping;
    map.anisotropy = 2;
    return { map, wallTop: height / sheet.height };
}

function facadeStyle(building) {
    if (building.id === 'A-1') return 'teaching';
    if (building.id === '廊桥') return 'bridge';
    if (building.id === 'B-1' || building.id === '入口厅') return 'arcade';
    if (building.id.startsWith('B-') || building.id === '连廊') return 'dorm';
    return null;
}

function addFacades(group, buildings) {
    const batches = new Map();
    for (const building of buildings) {
        const style = facadeStyle(building);
        for (const block of building.blocks) {
            const groundRatio = block.y0 > 0 || !building.gf ? 1 / block.floors : Math.min(1, building.gf / block.h);
            const key = `${style}/${block.floors}/${groundRatio}`;
            if (!batches.has(key)) {
                batches.set(key, { ...facadeTexture(style, block.floors, groundRatio), pieces: [] });
            }
            const { pieces, wallTop } = batches.get(key);
            const roof = new THREE.Vector2(.5, (1 + wallTop) / 2);
            // 沿实际墙段分配整数个开间，窄柱只取墙边的石材，避免转角出现半扇窗。
            const UVGenerator = {
                generateTopUV: () => [roof, roof, roof],
                generateSideWallUV(_, vertices, a, b) {
                    const length = Math.hypot(vertices[a * 3] - vertices[b * 3], vertices[a * 3 + 1] - vertices[b * 3 + 1]);
                    const bays = length < 2.2 ? 0 : Math.max(1, Math.round(length / (style === 'teaching' ? 7 : 4.6)));
                    return [new THREE.Vector2(0, 0), new THREE.Vector2(bays, 0),
                        new THREE.Vector2(bays, wallTop), new THREE.Vector2(0, wallTop)];
                },
            };
            const geometry = new THREE.ExtrudeGeometry(shapeFrom([block.poly, ...block.holes]), {
                depth: block.h, bevelEnabled: false, UVGenerator,
            });
            pieces.push(geometry.rotateX(-Math.PI / 2).translate(0, block.y0, 0));
        }
    }
    for (const { map, pieces } of batches.values()) {
        const material = new THREE.MeshLambertMaterial({ map, color: dark ? 0xcad4ec : 0xffffff });
        group.add(new THREE.Mesh(mergeGeometries(pieces), material));
        pieces.forEach(piece => piece.dispose());
    }
}

function addLines(group, lines, color, close = false) {
    const material = new THREE.LineBasicMaterial({ color });
    for (const line of lines) {
        const points = line.map(([east, south]) => new THREE.Vector3(east, 1.28, south));
        const geometry = new THREE.BufferGeometry().setFromPoints(points);
        group.add(close ? new THREE.LineLoop(geometry, material) : new THREE.Line(geometry, material));
    }
}

const labels = [];

function addLabel(text, position, { floor = null, target = false, detail = false } = {}) {
    const label = document.createElement('span');
    label.className = target ? 'map-label target' : 'map-label';
    label.textContent = text;
    label.hidden = true;
    mapLabels.append(label);
    const item = { label, position, floor, target, detail };
    labels.push(item);
    return item;
}

function addDoors(group, rooms, targetRoom, floorBase) {
    for (const entry of rooms) {
        const selected = entry === targetRoom;
        if (entry.demo && !selected) continue;
        const radius = selected ? 1.7 : .62;
        const marker = new THREE.Mesh(new THREE.CircleGeometry(radius, 16).rotateX(-Math.PI / 2), new THREE.MeshBasicMaterial({ color: selected ? doorColor : colors.line }));
        marker.position.set(entry.door[0], floorBase + 1.4, entry.door[1]);
        group.add(marker);
        if (selected) {
            const halo = new THREE.Mesh(new THREE.RingGeometry(2.2, 2.65, 24).rotateX(-Math.PI / 2), new THREE.MeshBasicMaterial({ color: doorColor }));
            halo.position.copy(marker.position);
            group.add(halo);
        }
    }
}

const key = value => value.normalize('NFKC').toUpperCase().replace(/[\s\-‐‑–—−_]/g, '');
const floorTilt = Math.atan(Math.hypot(.25, .55));
const overviewPolarLimit = Math.PI * .49;
// 选中层升起后停在楼顶上方这段距离处。
const pullOutGap = 6;
const unfoldDuration = 920;

async function start() {
    roomLabel.textContent = room;
    const response = await fetch('/classroom-map.json');
    if (!response.ok) throw new Error('Map data unavailable');
    const map = await response.json();
    const teachingBuilding = map.buildings.find(building => building.id === 'A-1');
    const buildingHeight = Math.max(...teachingBuilding.blocks.map(block => block.y0 + block.h));
    const bridge = map.bridge;
    const matches = map.floors.flatMap(floor => floor.rooms.filter(entry => key(entry.code) === key(room)).map(entry => ({ floor, entry })));
    const target = matches.length === 1 ? matches[0] : null;
    const address = target
        ? `${target.floor.name} · ${target.floor.number} 楼${target.entry.demo ? ' · 演示位置' : ''}`
        : '校园地图找不到这个教室';
    let selected = target?.floor.number ?? 1;
    const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, alpha: false });
    renderer.setPixelRatio(Math.min(devicePixelRatio, 1.5));
    const scene = new THREE.Scene();
    scene.background = new THREE.Color(colors.ground);
    scene.add(new THREE.HemisphereLight(0xffffff, 0xb8afa0, 1.65));
    const sun = new THREE.DirectionalLight(0xffefda, 1.4);
    sun.position.set(-260, 420, 520);
    scene.add(sun);

    const campus = new THREE.Group();
    const stack = new THREE.Group();
    const teaching = new THREE.Group();
    scene.add(campus, stack, teaching);
    let needsRender = true;
    const { x0, x1, z0, z1 } = map.ground;
    const textures = new THREE.TextureLoader();
    const [satellite, plan] = await Promise.all([textures.loadAsync('ground-sat.jpg'), textures.loadAsync('ground.jpg')]);
    plan.colorSpace = satellite.colorSpace = THREE.SRGBColorSpace;
    plan.anisotropy = satellite.anisotropy = Math.min(renderer.capabilities.getMaxAnisotropy(), 8);
    const softenedImage = document.createElement('canvas');
    softenedImage.width = 160;
    softenedImage.height = Math.round(160 * satellite.image.height / satellite.image.width);
    softenedImage.getContext('2d').drawImage(satellite.image, 0, 0, softenedImage.width, softenedImage.height);
    const softenedSatellite = new THREE.CanvasTexture(softenedImage);
    softenedSatellite.colorSpace = THREE.SRGBColorSpace;
    // 地面用自定义着色器：在原始卫星图和缩小后的模糊图之间按 soften 混合，
    // 同时把颜色从纯白过渡到楼层视图的压暗值，切换时不需要瞬间换图。
    const softenedTint = new THREE.Color(dark ? 0x929292 : 0xc2c2c2);
    const white = new THREE.Color(0xffffff);
    const material = new THREE.ShaderMaterial({
        uniforms: {
            sharpMap: { value: satellite },
            softMap: { value: softenedSatellite },
            soften: { value: 0 },
            tint: { value: white.clone() },
        },
        vertexShader: `
            varying vec2 vUv;
            void main() {
                vUv = uv;
                gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
            }
        `,
        fragmentShader: `
            uniform sampler2D sharpMap;
            uniform sampler2D softMap;
            uniform float soften;
            uniform vec3 tint;
            varying vec2 vUv;
            void main() {
                vec4 sharp = texture2D(sharpMap, vUv);
                vec4 soft = texture2D(softMap, vUv);
                gl_FragColor = vec4(mix(sharp.rgb, soft.rgb, soften) * tint, 1.0);
            }
        `,
    });
    const groundGeometry = new THREE.ShapeGeometry(shapeFrom([map.boundary])).rotateX(-Math.PI / 2);
    const vertices = groundGeometry.getAttribute('position');
    const coordinates = [];
    for (let index = 0; index < vertices.count; index++) {
        coordinates.push((vertices.getX(index) - x0) / (x1 - x0), (z1 - vertices.getZ(index)) / (z1 - z0));
    }
    groundGeometry.setAttribute('uv', new THREE.Float32BufferAttribute(coordinates, 2));
    const ground = new THREE.Mesh(groundGeometry, material);
    ground.position.y = -.35;
    scene.add(ground);
    let satelliteBase = true;
    let softenTarget = 0;
    imageryButton.addEventListener('click', () => {
        satelliteBase = !satelliteBase;
        material.uniforms.sharpMap.value = satelliteBase ? satellite : plan;
        imageryButton.textContent = satelliteBase ? '卫星' : '线稿';
        imageryButton.setAttribute('aria-pressed', String(satelliteBase));
        needsRender = true;
    });

    addFacades(teaching, [teachingExterior(teachingBuilding)]);
    addEntrances(teaching, campus, dark, params);
    // 风雨长廊外观贴地，楼层连通判断仍用原始标高。
    const exteriorBuildings = map.buildings.map(building => building.id === '廊桥' ? {
        ...building,
        blocks: building.blocks.map(block => ({ ...block, y0: ground.position.y })),
    } : building);
    addFacades(campus, exteriorBuildings.filter(building => building !== teachingBuilding && facadeStyle(building)));
    for (const building of exteriorBuildings) {
        const isTeaching = building.id === 'A-1';
        const isBridge = building.id === '廊桥';
        if (!facadeStyle(building)) {
            for (const block of building.blocks) {
                addVolume(campus, [block.poly, ...block.holes], block.y0, block.h, colors.house, colors.line);
            }
        }
        if (isTeaching || building.id === 'B-1' || isBridge) {
            const [left, top, right, bottom] = building.bbox;
            const height = Math.max(...building.blocks.map(block => block.y0 + block.h));
            const label = addLabel(building.name, new THREE.Vector3((left + right) / 2, height + 3, (top + bottom) / 2));
            if (isBridge) label.label.classList.add('bridge-label');
        }
    }
    let marker;
    if (target) {
        marker = new THREE.Mesh(new THREE.SphereGeometry(2.5, 14, 10), new THREE.MeshBasicMaterial({ color: doorColor }));
        marker.position.set(target.entry.door[0], 32, target.entry.door[1]);
        teaching.add(marker);
    }

    const floors = map.floors.map(floor => {
        const group = new THREE.Group();
        const sliceMaterial = new THREE.MeshLambertMaterial({ color: colors.teaching });
        sliceMaterial.transparent = true;
        const sliceHeight = floor.number === 1 ? teachingBuilding.gf : teachingBuilding.fh;
        const outlines = floor.number <= 6 ? [floor.outline] : teachingBuilding.blocks
            .filter(block => block.floors >= floor.number).map(block => [block.poly, ...block.holes]);
        const pieces = outlines.map(rings => {
            const geometry = new THREE.ExtrudeGeometry(shapeFrom(rings), { depth: sliceHeight - .2, bevelEnabled: false });
            return geometry.rotateX(-Math.PI / 2).translate(0, floor.base, 0);
        });
        const slice = new THREE.Mesh(mergeGeometries(pieces), sliceMaterial);
        pieces.forEach(piece => piece.dispose());
        slice.visible = false;
        scene.add(slice);
        if (floor.number === 7) {
            for (const block of teachingBuilding.blocks.filter(block => block.floors >= floor.number)) {
                addVolume(group, [block.poly, ...block.holes], floor.base, 1.2, colors.floor, colors.line);
            }
        } else {
            addVolume(group, floor.outline, floor.base, 1.2, colors.floor, colors.line);
        }
        const corridorLines = new THREE.Group();
        addLines(corridorLines, floor.corridors, dark ? 0x8da9ca : 0x729bbc);
        corridorLines.position.y = floor.base;
        group.add(corridorLines);
        if (floor.walls.length) {
            const wallLines = new THREE.Group();
            addLines(wallLines, floor.walls, colors.line);
            wallLines.position.y = floor.base;
            group.add(wallLines);
        }
        if (floor.schematicRooms.length) {
            const roomLines = new THREE.Group();
            addLines(roomLines, floor.schematicRooms, colors.line, true);
            roomLines.position.y = floor.base;
            group.add(roomLines);
        }
        addDoors(group, floor.rooms, target?.entry, floor.base);
        for (const entry of floor.rooms.filter(entry => !entry.demo || entry === target?.entry)) {
            addLabel(entry.code, new THREE.Vector3(entry.door[0], floor.base + 2.8, entry.door[1]), {
                floor: floor.number, target: entry === target?.entry, detail: true,
            });
        }
        if (bridge) {
            const [, north, right, south] = bridge.bbox;
            const centerSouth = (north + south) / 2;
            const connects = bridge.blocks.some(block => floor.base >= block.y0 && floor.base < block.y0 + block.h);
            if (connects) {
                for (const block of bridge.blocks) addVolume(group, [block.poly, ...block.holes], floor.base + .9, .8, colors.bridge, colors.bridge);
            }
            const label = addLabel(connects ? bridge.name : `${bridge.name}方位`, new THREE.Vector3(
                right - (connects ? 18 : 5), floor.base + 3, centerSouth,
            ), { floor: floor.number });
            label.label.classList.add('bridge-label');
        }
        stack.add(group);
        return { floor, group, slice };
    });

    const camera = new THREE.PerspectiveCamera(42, 1, 2, 4500);
    const floorCamera = new THREE.OrthographicCamera(-1, 1, 1, -1, .3, 4500);
    camera.position.set(760, 330, 720);
    const controls = new OrbitControls(camera, canvas);
    controls.enableDamping = true;
    controls.maxPolarAngle = overviewPolarLimit;
    controls.minDistance = 28;
    controls.maxDistance = 1700;
    let mode = 'overview';
    let transition;
    let sceneFade;
    let explosion;
    const projected = new THREE.Vector3();

    function renderLabels(activeCamera, pixelsPerMetre) {
        const width = canvas.clientWidth;
        const height = canvas.clientHeight;
        const visibleFloor = mode === 'door' ? target?.floor.number : selected;
        const occupied = [];
        for (const item of labels) {
            const visible = mode === 'overview' ? item.floor === null : mode !== 'gate' && !explosion && item.floor === visibleFloor;
            if (!visible) {
                if (!item.label.hidden) item.label.hidden = true;
                continue;
            }
            projected.copy(item.position);
            projected.project(activeCamera);
            const horizontal = (projected.x + 1) * width / 2;
            const vertical = (1 - projected.y) * height / 2;
            const withinView = projected.z > -1 && projected.z < 1 && horizontal > 20 && horizontal < width - 20 && vertical > 15 && vertical < height - 20;
            const show = withinView && (item.target || !item.detail || pixelsPerMetre > 1.2 &&
                !occupied.some(([left, top]) => Math.abs(horizontal - left) < 35 && Math.abs(vertical - top) < 16));
            item.label.hidden = !show;
            if (show) {
                occupied.push([horizontal, vertical]);
                item.label.style.transform = `translate(${horizontal}px, ${vertical - 5}px) translate(-50%, -100%)`;
            }
        }
    }
    function showSelectedFloor() {
        for (const { floor, group } of floors) {
            group.visible = !explosion && floor.number === selected;
        }
        for (const button of floorButtons.children) {
            button.setAttribute('aria-pressed', String(Number(button.dataset.floor) === selected));
        }
        status.textContent = `${address} · 当前查看 ${selected} 楼${floors.find(({ floor }) => floor.number === selected).floor.schematicRooms.length ? ' · 示意平面' : ''}`;
        needsRender = true;
    }

    function fadeScene() {
        sceneFade?.cancel();
        if (reducedMotion.matches) return;
        sceneFade = mapLabels.animate([{ opacity: .45 }, { opacity: 1 }], { duration: 250, easing: 'ease-out' });
    }

    function finishCameraMove() {
        transition = null;
        controls.minPolarAngle = mode === 'levels' ? floorTilt : 0;
        controls.maxPolarAngle = mode === 'levels' ? floorTilt : overviewPolarLimit;
    }

    function moveCamera(center, offset, fitOnMobile = true) {
        const narrow = canvas.clientWidth / Math.max(canvas.clientHeight, 1) < .85;
        const factor = fitOnMobile && narrow ? (mode === 'door' ? 1.15 : 1.95) : 1;
        const destination = center.clone().add(new THREE.Vector3(...offset).multiplyScalar(factor));
        if (reducedMotion.matches) {
            controls.target.copy(center);
            camera.position.copy(destination);
            finishCameraMove();
            return;
        }
        controls.minPolarAngle = 0;
        controls.maxPolarAngle = overviewPolarLimit;
        transition = {
            time: explosion?.start ?? performance.now(),
            duration: explosion ? unfoldDuration : 480,
            from: camera.position.clone(), focus: controls.target.clone(), to: destination, center,
        };
    }

    function setView(next) {
        const exterior = next === 'overview' || next === 'gate';
        const unfold = (mode === 'overview' || mode === 'gate') && next === 'levels' && !reducedMotion.matches;
        explosion = unfold ? { start: performance.now() } : null;
        for (const { slice, group } of floors) {
            slice.position.y = 0;
            slice.visible = false;
            group.position.y = 0;
        }
        mode = next;
        scene.background.set(next === 'gate' ? (dark ? 0x263c58 : 0xb9daf6) : colors.ground);
        if (marker && !unfold) marker.visible = next === 'overview';
        needsRender = true;
        for (const buildings of [teaching, campus]) {
            buildings.visible = exterior || unfold;
            buildings.scale.y = 1;
            buildings.position.y = 0;
        }
        // 进入楼层时从一开始就用模糊底图：底图的变化落在画面变模糊的过渡里，
        // 动画过程中不再换图，结束时也就不会突然变暗。
        softenTarget = exterior ? 0 : 1;
        stack.visible = !exterior;
        bridgeLabel.hidden = !bridge;
        imageryButton.hidden = !exterior;
        floorButtons.hidden = next !== 'levels';
        for (const button of [overview, gate, levels, door]) {
            button.setAttribute('aria-pressed', String(next === button.id));
        }
        status.textContent = address;
        if (next === 'overview') moveCamera(new THREE.Vector3(487, 14, 415), [148, 155, 178]);
        if (next === 'gate') {
            const distance = Math.max(86, 29 / Math.max(camera.aspect, .32));
            moveCamera(new THREE.Vector3(entranceX, 21, entranceZ), [0, 3, distance], false);
        }
        if (next === 'levels') {
            showSelectedFloor();
            const distance = 125 / (Math.tan(THREE.MathUtils.degToRad(camera.fov / 2)) * Math.min(camera.aspect, 1));
            const offset = new THREE.Vector3(.25, 1, .55).setLength(distance);
            moveCamera(new THREE.Vector3(520, floors[selected - 1].floor.base, 414), offset.toArray(), false);
        }
        if (next === 'door') {
            for (const { floor, group } of floors) group.visible = floor === target.floor;
            moveCamera(new THREE.Vector3(target.entry.door[0], target.floor.base + 1, target.entry.door[1]), [22, 47, 43]);
        }
    }

    for (const { floor } of floors) {
        const button = document.createElement('button');
        button.dataset.floor = floor.number;
        button.textContent = `${floor.number} 楼`;
        button.addEventListener('click', () => {
            if (selected === floor.number) return;
            const heightChange = floor.base - floors[selected - 1].floor.base;
            selected = floor.number;
            showSelectedFloor();
            if (transition) {
                transition.center.y += heightChange;
                transition.to.y += heightChange;
            } else {
                camera.position.y += heightChange;
                controls.target.y += heightChange;
            }
            fadeScene();
        });
        floorButtons.append(button);
    }
    function switchView(next) {
        if (next === mode) return;
        setView(next);
        fadeScene();
    }

    overview.addEventListener('click', () => switchView('overview'));
    gate.addEventListener('click', () => switchView('gate'));
    levels.addEventListener('click', () => switchView('levels'));
    door.disabled = !target;
    if (target) door.addEventListener('click', () => switchView('door'));
    controls.addEventListener('start', finishCameraMove);

    const resize = () => {
        const width = canvas.clientWidth;
        const height = canvas.clientHeight;
        if (!width || !height) return;
        const pixelRatio = renderer.getPixelRatio();
        if (canvas.width === Math.floor(width * pixelRatio) && canvas.height === Math.floor(height * pixelRatio) && camera.aspect === width / height) return;
        renderer.setSize(width, height, false);
        camera.aspect = width / height;
        camera.updateProjectionMatrix();
        needsRender = true;
    };
    new ResizeObserver(resize).observe(canvas);
    resize();
    setView('overview');
    renderer.setAnimationLoop(time => {
        const moving = transition != null;
        const unfolding = explosion != null;
        // 地面在清晰和模糊之间按帧过渡：每帧向目标值靠近，过渡期间持续重绘。
        const softenNow = material.uniforms.soften.value;
        if (!reducedMotion.matches && Math.abs(softenNow - softenTarget) > .002) {
            material.uniforms.soften.value += (softenTarget - softenNow) * .08;
            material.uniforms.tint.value.lerpColors(white, softenedTint, material.uniforms.soften.value);
            needsRender = true;
        } else if (softenNow !== softenTarget) {
            material.uniforms.soften.value = softenTarget;
            material.uniforms.tint.value.lerpColors(white, softenedTint, softenTarget);
            needsRender = true;
        }
        if (explosion) {
            const elapsed = Math.max(0, time - explosion.start);
            const settle = THREE.MathUtils.smoothstep(elapsed, 480, unfoldDuration);
            const retract = THREE.MathUtils.smoothstep(elapsed, 320, 740);
            // 楼层升出后，周围楼体逐渐收至地面下，避免最后一帧整片消失。
            for (const buildings of [teaching, campus]) {
                buildings.visible = retract < 1;
                buildings.scale.y = 1 - retract;
                buildings.position.y = -retract;
            }
            const revealPlan = THREE.MathUtils.smoothstep(elapsed, 380, 540);
            for (const { floor, slice, group } of floors) {
                const active = floor.number === selected;
                // 只有选中的那一层从完整的楼体里升到楼顶上方，其余楼层保持不动。
                const progress = THREE.MathUtils.clamp(elapsed / 480, 0, 1);
                const lift = (buildingHeight - floor.base + pullOutGap) * (1 - (1 - progress) ** 3);
                slice.position.y = lift * (1 - settle);
                // 薄片的底边还在楼体里时不显示；整层离开楼顶后，按底边高出楼顶的比例淡入。
                const revealed = THREE.MathUtils.clamp((floor.base + lift - buildingHeight) / pullOutGap, 0, 1);
                slice.visible = active && revealed > 0 && revealPlan < 1;
                slice.material.opacity = revealed * (1 - revealPlan);
                group.visible = active && revealPlan > 0;
                group.position.y = active ? slice.position.y : 0;
            }
            if (elapsed >= unfoldDuration) {
                explosion = null;
                fadeScene();
            }
        }
        if (transition) {
            const progress = THREE.MathUtils.clamp((time - transition.time) / transition.duration, 0, 1);
            const easing = progress * progress * (3 - 2 * progress);
            camera.position.lerpVectors(transition.from, transition.to, easing);
            controls.target.lerpVectors(transition.focus, transition.center, easing);
            if (progress === 1) finishCameraMove();
        }
        if (controls.update() || moving || unfolding || needsRender) {
            const distance = controls.getDistance();
            const halfHeight = distance * Math.tan(THREE.MathUtils.degToRad(camera.fov / 2));
            const blend = explosion ? THREE.MathUtils.smoothstep(time - explosion.start, 320, unfoldDuration) : 1;
            let activeCamera = camera;
            if (mode === 'levels' && blend > 0) {
                floorCamera.left = -halfHeight * camera.aspect;
                floorCamera.right = halfHeight * camera.aspect;
                floorCamera.top = halfHeight;
                floorCamera.bottom = -halfHeight;
                floorCamera.position.copy(camera.position);
                floorCamera.quaternion.copy(camera.quaternion);
                floorCamera.updateProjectionMatrix();
                if (blend < 1) {
                    // 将焦点处的透视齐次坐标 w 归一到 1，混合投影时焦平面的尺寸保持不变。
                    const projection = floorCamera.projectionMatrix;
                    const perspective = camera.projectionMatrix.elements;
                    for (let i = 0; i < 16; i++) {
                        projection.elements[i] = THREE.MathUtils.lerp(perspective[i] / distance, projection.elements[i], blend);
                    }
                    floorCamera.projectionMatrixInverse.copy(projection).invert();
                }
                activeCamera = floorCamera;
            }
            renderer.render(scene, activeCamera);
            renderLabels(activeCamera, canvas.clientHeight / (2 * halfHeight));
            needsRender = false;
        }
    });
}

start().catch(error => {
    console.error(error);
    status.textContent = '校园地图加载失败';
    [overview, gate, levels, door].forEach(button => { button.disabled = true; });
});
