import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';

const reference = new URL('../buildcut/campus-locator/', import.meta.url);
const campus = JSON.parse(readFileSync(new URL('src/data/campus.json', reference), 'utf8'));
const annotations = JSON.parse(readFileSync(new URL('data/annotations.json', reference), 'utf8'));
const target = new URL('../app/src/main/assets/', import.meta.url);

const buildings = campus.buildings.map(({ id, name, bbox, floors, gf, fh, blocks }) => ({
    id,
    name: id === '廊桥' ? '风雨长廊' : name,
    bbox,
    floors,
    gf,
    fh,
    blocks: id === 'A-1' ? blocks.map(block => {
        if (block.floors <= 4 || !block.poly.every(([east, south]) =>
            east >= 533 && east <= 573 && south >= 423.5 && south <= 446.5)) return block;
        return { ...block, floors: 4, h: Number((gf + 3 * fh).toFixed(2)) };
    }) : blocks,
}));
const teachingBuilding = campus.buildings.find(({ id }) => id === 'A-1');
const groundRooms = annotations.buildings[teachingBuilding.id][1].rooms;
const northDoors = campus.rooms.A[1]
    .filter(({ door: [east, south] }) => east >= 475 && east <= 565 && south >= 337 && south <= 344)
    .map(({ door }) => door)
    .sort(([left], [right]) => left - right);
const demoRooms = [...'ABCD'].flatMap(zone => {
    const doors = zone === 'B' ? northDoors : groundRooms.filter(({ code }) => code.startsWith(`${zone}1`))
        .sort((left, right) => left.code.localeCompare(right.code)).map(({ door }) => door);
    if (!doors.length) throw new Error(`Missing demo anchors for ${zone}`);
    return Array.from({ length: 30 }, (_, index) => ({
        code: `${zone}${101 + index}`,
        door: doors[Math.floor(index * doors.length / 30)],
        demo: true,
    }));
});
const timetableDemoAnchors = {
    F319: 'F320',
    F504: 'F505',
    F507: 'F509',
    F606: 'F605',
    J608: 'J604',
};

function floorOutline(outline, rooms, number) {
    const southDoors = rooms.filter(({ code }) => code.startsWith('F南'));
    if (number < 2 || number > 4 || !southDoors.length) return [outline.poly, ...outline.holes];

    const west = Math.min(...southDoors.map(({ door }) => door[0])) - 5.5;
    let joined = false;
    const holes = outline.holes.map(ring => ring.flatMap((point, index) => {
        const next = ring[(index + 1) % ring.length];
        if (point[0] !== 573 || point[1] !== 419 || next[0] !== 573 || next[1] !== 446.5) return [point];
        joined = true;
        return [point, [573, 423.5], [west, 423.5], [west, 446.5]];
    }));
    if (!joined) throw new Error(`Missing F-south courtyard edge on floor ${number}`);
    return [outline.poly, ...holes];
}

const floors = Array.from({ length: teachingBuilding.floors }, (_, index) => {
        const number = index + 1;
        const plan = annotations.buildings[teachingBuilding.id]?.[number];
        const outline = campus.plates.A[number === 6 ? 5 : number];
        const hasFSouth = number <= 4;
        const markedRooms = (plan?.rooms ?? [])
            .filter(({ code }) => hasFSouth || !code.startsWith('F南'))
            .map(({ code, door }) => ({ code, door }));
        const corridors = (plan?.corridors ?? []).filter(line => hasFSouth || !line.every(
            ([east, south]) => east >= 533 && east <= 573 && south >= 423.5 && south <= 446.5,
        ));
        const markedByCode = new Map(markedRooms.map(room => [room.code, room]));
        const additions = number === 1 ? [...demoRooms] : [];
        for (const [code, anchorCode] of Object.entries(timetableDemoAnchors)) {
            if (Number(code.at(-3)) !== number || markedByCode.has(code)) continue;
            const anchor = markedByCode.get(anchorCode);
            if (!anchor) throw new Error(`Missing demo anchor ${anchorCode} for ${code}`);
            additions.push({ code, door: anchor.door, demo: true });
        }
        return {
            building: teachingBuilding.id,
            number,
            name: teachingBuilding.name,
            base: number === 1 ? 0 : teachingBuilding.gf + (number - 2) * teachingBuilding.fh,
            outline: floorOutline(outline, markedRooms, number),
            corridors,
            walls: plan?.walls ?? [],
            schematicRooms: plan ? [] : campus.rooms.A[number].map(({ poly }) => poly),
            rooms: markedRooms.concat(additions.filter(({ code }) => !markedByCode.has(code))),
        };
});

mkdirSync(target, { recursive: true });
writeFileSync(new URL('classroom-map.json', target), JSON.stringify({ ground: campus.ground, boundary: campus.boundary, buildings, bridge: buildings.find(({ id }) => id === '廊桥'), floors }) + '\n');
writeFileSync(new URL('classroom-rooms.txt', target), floors.flatMap(({ rooms }) => rooms.map(({ code }) => code)).join('\n') + '\n');
