"""Cuts the ammo container Blockbench models into one block model per piece of a container.

Re-run after changing the models or textures:
    python3 tools/cut_ammo_container.py <folder with the three .bbmodel files and their pngs>

Sources (one cube each, length along Z, front at the north end):
    ammo_container_2x2.bbmodel     2 wide, 2 tall, 3 long
    ammo_container_1x1.bbmodel     1 wide, 1 tall, 3 long
    ammo_container_single.bbmodel  1x1x1, plus a column of three tiles (top / middle / bottom) at
                                   (32,32) (32,16) (16,32), used for the long faces of a 2x2x1
Writes models/block/ammo_container/*.json and textures/block/ammo_container_{2x2,1x1,single}.png.
"""
import json, os, sys, shutil
from PIL import Image

SRC = sys.argv[1]
REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(REPO, 'src/main/resources/assets/letitwalk_autopilot')
MODELS = os.path.join(ASSETS, 'models/block/ammo_container')
TEX = os.path.join(ASSETS, 'textures/block')
NS = 'letitwalk_autopilot:block/'


def find(name):
    for root, _, files in os.walk(SRC):
        if name in files:
            return os.path.join(root, name)
    sys.exit('missing ' + name)


def load(name):
    d = json.load(open(find(name + '.bbmodel')))
    cube = d['elements'][0]
    return cube['from'], cube['to'], {k: v['uv'] for k, v in cube['faces'].items()}, d['resolution']['width']


# For each face: the world axis its u and v follow, and whether they run against that axis (Minecraft's default UVs).
FACE_AXES = {
    'north': ((0, True), (1, True)), 'south': ((0, False), (1, True)),
    'east': ((2, True), (1, True)), 'west': ((2, False), (1, True)),
    'up': ((0, False), (2, False)), 'down': ((0, False), (2, True)),
}


def param(face, axis, F, T, lo, hi):
    """Where a cell's edges fall along a face's u (axis 0) or v (axis 1), from 0 to 1."""
    world, reverse = FACE_AXES[face][axis]
    a = (lo[world] - F[world]) / (T[world] - F[world])
    b = (hi[world] - F[world]) / (T[world] - F[world])
    return (1 - b, 1 - a) if reverse else (a, b)


AXIS_OF = {'north': 2, 'south': 2, 'east': 0, 'west': 0, 'up': 1, 'down': 1}
OUTER = {'north': False, 'south': True, 'east': True, 'west': False, 'up': True, 'down': False}


def cut(src, cell):
    """Faces of one 16^3 cell (cell = indices along x, y, z) of a source cube that lie on its outside."""
    F, T, uvs, size = src
    lo = [F[i] + 16 * cell[i] for i in range(3)]
    hi = [l + 16 for l in lo]
    faces = {}
    for face, uv in uvs.items():
        ax = AXIS_OF[face]
        if (hi[ax] if OUTER[face] else lo[ax]) != (T[ax] if OUTER[face] else F[ax]):
            continue
        u0, u1 = param(face, 0, F, T, lo, hi)
        v0, v1 = param(face, 1, F, T, lo, hi)
        faces[face] = [uv[0] + (uv[2] - uv[0]) * u0, uv[1] + (uv[3] - uv[1]) * v0,
                       uv[0] + (uv[2] - uv[0]) * u1, uv[1] + (uv[3] - uv[1]) * v1]
    return faces


def write(name, texture, size, faces):
    s = 16 / size
    model = {
        'parent': 'minecraft:block/block',
        'textures': {'0': NS + texture, 'particle': NS + texture},
        'elements': [{'from': [0, 0, 0], 'to': [16, 16, 16], 'faces': {
            f: {'uv': [round(c * s, 4) for c in uv], 'texture': '#0', 'cullface': f} for f, uv in faces.items()}}],
    }
    with open(os.path.join(MODELS, name + '.json'), 'w') as out:
        json.dump(model, out, indent=1)


os.makedirs(MODELS, exist_ok=True)
wide, narrow, single = load('ammo_container_2x2'), load('ammo_container_1x1'), load('ammo_container_single')
SECTIONS = {'front': 0, 'middle': 1, 'back': 2}

for sec, z in SECTIONS.items():
    write('narrow_' + sec, 'ammo_container_1x1', narrow[3], cut(narrow, (0, 0, z)))
    for x in (0, 1):
        for y in (0, 1):
            write(f'wide_{sec}_{"right" if x else "left"}_{"upper" if y else "lower"}',
                  'ammo_container_2x2', wide[3], cut(wide, (x, y, z)))
write('narrow_solo', 'ammo_container_single', single[3], cut(single, (0, 0, 0)))

# A 2x2x1: the end caps come from the 2x2's ends; the long faces from the single model's spare column.
# Up and down need that column turned on its side, so it is added, turned, to a copy of the single texture.
img = Image.open(find('ammo_container_single.png')).convert('RGBA')
k = img.width // 64
top, bottom = img.crop((32 * k, 32 * k, 48 * k, 48 * k)), img.crop((16 * k, 32 * k, 32 * k, 48 * k))
img.paste(top.rotate(90), (48 * k, 0))      # open side on the right: the left block of a pair
img.paste(bottom.rotate(90), (48 * k, 16 * k))  # open side on the left: the right block
img.save(os.path.join(TEX, 'ammo_container_single.png'))
TOP, BOTTOM, LEFT, RIGHT = [32, 32, 48, 48], [16, 32, 32, 48], [48, 0, 64, 16], [48, 16, 64, 32]
for x in (0, 1):
    for y in (0, 1):
        caps = {**cut(wide, (x, y, 0)), **cut(wide, (x, y, 2))}
        faces = {f: uv for f, uv in caps.items() if f in ('north', 'south')}
        long_faces = {}
        if x == 0:
            long_faces['west'] = TOP if y else BOTTOM
        else:
            long_faces['east'] = TOP if y else BOTTOM
        if y:
            long_faces['up'] = LEFT if x == 0 else RIGHT
        else:
            long_faces['down'] = LEFT if x == 0 else RIGHT
        # The caps live on the 2x2 texture and the rest on the single one: two textures, two elements.
        s2, s1 = 16 / wide[3], 16 / single[3]
        model = {
            'parent': 'minecraft:block/block',
            'textures': {'0': NS + 'ammo_container_2x2', '1': NS + 'ammo_container_single',
                         'particle': NS + 'ammo_container_2x2'},
            'elements': [{'from': [0, 0, 0], 'to': [16, 16, 16], 'faces': {
                **{f: {'uv': [round(c * s2, 4) for c in uv], 'texture': '#0', 'cullface': f}
                   for f, uv in faces.items()},
                **{f: {'uv': [round(c * s1, 4) for c in uv], 'texture': '#1', 'cullface': f}
                   for f, uv in long_faces.items()}}}],
        }
        with open(os.path.join(MODELS, f'wide_solo_{"right" if x else "left"}_{"upper" if y else "lower"}.json'), 'w') as out:
            json.dump(model, out, indent=1)

for n in ('ammo_container_2x2', 'ammo_container_1x1'):
    shutil.copy(find(n + '.png'), os.path.join(TEX, n + '.png'))
print('models:', sorted(os.listdir(MODELS)))
