import * as THREE from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { mergeGeometries } from 'three/addons/utils/BufferGeometryUtils.js';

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
const room = new URLSearchParams(location.search).get('room') ?? '';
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

function addFacade(group, building, color, edgeColor) {
    const bands = [];
    const windows = [];
    for (const block of building.blocks) {
        const rings = [block.poly, ...block.holes];
        addVolume(group, rings, block.y0, block.h, color, edgeColor);
        for (const ring of rings) {
            for (let index = 0; index < ring.length; index++) {
                const [east, south] = ring[index];
                const [endEast, endSouth] = ring[(index + 1) % ring.length];
                const width = Math.hypot(endEast - east, endSouth - south);
                if (width < 2) continue;
                const bays = Math.max(1, Math.floor(width / 3.9));
                const wall = (position, height) => [east + (endEast - east) * position, height, south + (endSouth - south) * position];
                for (let level = 0; level < block.floors; level++) {
                    const bottom = block.y0 + level * block.h / block.floors;
                    const floorHeight = block.h / block.floors;
                    if (level > 0) bands.push(...wall(0, bottom), ...wall(1, bottom));
                    for (let bay = 0; bay < bays; bay++) {
                        const left = (bay + .25) / bays;
                        const right = (bay + .75) / bays;
                        const sill = bottom + floorHeight * .34;
                        const head = bottom + floorHeight * .78;
                        windows.push(...wall(left, sill), ...wall(right, sill), ...wall(right, head),
                            ...wall(left, sill), ...wall(right, head), ...wall(left, head));
                    }
                }
            }
        }
    }
    const bandGeometry = new THREE.BufferGeometry().setAttribute('position', new THREE.Float32BufferAttribute(bands, 3));
    group.add(new THREE.LineSegments(bandGeometry, new THREE.LineBasicMaterial({ color: edgeColor, transparent: true, opacity: .45 })));
    const glassGeometry = new THREE.BufferGeometry().setAttribute('position', new THREE.Float32BufferAttribute(windows, 3));
    group.add(new THREE.Mesh(glassGeometry, new THREE.MeshBasicMaterial({
        color: dark ? 0x87a1b6 : 0x577083, side: THREE.DoubleSide, polygonOffset: true, polygonOffsetFactor: -1, polygonOffsetUnits: -2,
    })));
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

    function updateGround(view) {
        // 只设定目标值，实际过渡在渲染循环里按帧完成。
        softenTarget = view !== 'overview' ? 1 : 0;
    }
    for (const building of map.buildings) {
        const isTeaching = building.id === 'A-1';
        const isBridge = building.id === '廊桥';
        if (isTeaching || building.id.startsWith('B-')) {
            addFacade(isTeaching ? teaching : campus, building, isTeaching ? (dark ? 0x879bb9 : 0xd8cbb4) : colors.house, colors.line);
        } else {
            for (const block of building.blocks) {
                addVolume(campus, [block.poly, ...block.holes], block.y0, block.h, isBridge ? colors.bridge : colors.house, isBridge ? colors.bridge : colors.line);
            }
        }
        if (isTeaching || building.id === 'B-1' || isBridge) {
            const [left, top, right, bottom] = building.bbox;
            const height = Math.max(...building.blocks.map(block => block.y0 + block.h));
            const label = addLabel(building.name, new THREE.Vector3((left + right) / 2, height + 3, (top + bottom) / 2));
            if (isBridge) label.label.classList.add('bridge-label');
        }
    }
    if (target) {
        const marker = new THREE.Mesh(new THREE.SphereGeometry(2.5, 14, 10), new THREE.MeshBasicMaterial({ color: doorColor }));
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
            const visible = mode === 'overview' ? item.floor === null : !explosion && item.floor === visibleFloor;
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
        const unfold = mode === 'overview' && next === 'levels' && !reducedMotion.matches;
        explosion = unfold ? { start: performance.now() } : null;
        for (const { slice, group } of floors) {
            slice.position.y = 0;
            slice.visible = false;
            group.position.y = 0;
        }
        mode = next;
        needsRender = true;
        for (const buildings of [teaching, campus]) {
            buildings.visible = next === 'overview' || unfold;
            buildings.scale.y = 1;
            buildings.position.y = 0;
        }
        // 进入楼层时从一开始就用模糊底图：底图的变化落在画面变模糊的过渡里，
        // 动画过程中不再换图，结束时也就不会突然变暗。
        updateGround(next);
        stack.visible = next !== 'overview';
        bridgeLabel.hidden = !bridge;
        imageryButton.hidden = next !== 'overview';
        floorButtons.hidden = next !== 'levels';
        for (const [button, id] of [[overview, 'overview'], [levels, 'levels'], [door, 'door']]) {
            button.setAttribute('aria-pressed', String(next === id));
        }
        status.textContent = address;
        if (next === 'overview') moveCamera(new THREE.Vector3(487, 14, 415), [148, 155, 178]);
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
    [overview, levels, door].forEach(button => { button.disabled = true; });
});
