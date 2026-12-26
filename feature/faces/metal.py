"""Перевести шейдеры эффектов (*Shaders.kt) на язык Metal: получаются *MetalShaders.kt для iPhone, по файлу на набор программ.

python3 feature/faces/metal.py --glslc ПУТЬ --spirv-cross ПУТЬ

Запускать после каждой правки шейдеров; забыл — упадёт MetalTextsTest.
glslc — из Android NDK 29: ndk/29.0.14206865/shader-tools/<система>/glslc.
spirv-cross — https://github.com/KhronosGroup/SPIRV-Cross, тег vulkan-sdk-1.4.370.0: на Маке make, на Windows cmake.
"""
import argparse, json, pathlib, re, subprocess, tempfile

COPY = {"copy": ("SceneShaders.FULL_VERTEX", "SceneShaders.COPY")}
ROOM = {"room": ("SceneShaders.FULL_VERTEX", "SceneShaders.ROOM")}
LIGHT = {"light": ("SceneShaders.FULL_VERTEX", "SceneShaders.LIGHT")}

EYES = {
    "rows": ("SceneShaders.FULL_VERTEX", "LiveShaders.LIGHT_ROWS"),
    "iris": ("SceneShaders.FULL_VERTEX", "EyeShaders.IRIS"),
    "mirror": ("LiveShaders.MIRROR_VERTEX", "LiveShaders.MIRROR"),
    "mouth": ("LiveShaders.MOUTH_VERTEX", "LiveShaders.MOUTH"),
}

# набор → вершинный и фрагментный текст каждой программы; те же пары — в наследниках ArtPrograms
KITS = {
    "Vomit": COPY | ROOM | LIGHT | {
        "film": ("SceneShaders.FULL_VERTEX", "FILM"),
        "dab": ("DAB_VERTEX", "DAB"),
        "mask": ("MASK_VERTEX", "MASK"),
        "segment": ("SEGMENT_VERTEX", "SEGMENT"),
        "skin": ("SKIN_VERTEX", "SKIN"),
        "surface": ("SceneShaders.FULL_VERTEX", "SURFACE"),
        "blur": ("SceneShaders.FULL_VERTEX", "BLUR"),
        "picture": ("PICTURE_VERTEX", "PICTURE"),
        "drop": ("DROP_VERTEX", "DROP"),
    },
    "Hole": COPY | {
        "head": ("LiveShaders.HEAD_VERTEX", "LiveShaders.HEAD"),
        "mouth": ("MOUTH_VERTEX", "MOUTH"),
        "street": ("SceneShaders.FULL_VERTEX", "STREET"),
        "lamp": ("SceneShaders.FULL_VERTEX", "LAMP"),
        "hole": ("SceneShaders.FULL_VERTEX", "HOLE"),
        "picture": ("SceneShaders.FULL_VERTEX", "PICTURE"),
        "spark": ("SPARK_VERTEX", "SPARK"),
    },
    "Gum": COPY | ROOM | LIGHT | {
        "relief": ("SceneShaders.FULL_VERTEX", "RELIEF"),
        "picture": ("PICTURE_VERTEX", "PICTURE"),
        "web": ("GumStringShaders.WEB_VERTEX", "GumStringShaders.WEB"),
        "skin": ("SKIN_VERTEX", "SKIN"),
        "rope": ("GumStringShaders.ROPE_VERTEX", "GumStringShaders.ROPE"),
        "ball": ("GumBallShaders.BALL_VERTEX", "GumBallShaders.BALL"),
        "tear": ("GumBallShaders.TEAR_VERTEX", "GumBallShaders.TEAR"),
        "shred": ("GumBallShaders.SHRED_VERTEX", "GumBallShaders.SHRED"),
    },
    "Midas": COPY | ROOM | {
        "shape": ("TILE_VERTEX", "SHAPE"),
        "capture": ("TILE_VERTEX", "CAPTURE"),
        "blur": ("SceneShaders.FULL_VERTEX", "BLUR"),
        "film": ("SceneShaders.FULL_VERTEX", "FILM"),
        "bump": ("SceneShaders.FULL_VERTEX", "BUMP"),
        "mirror": ("MIRROR_VERTEX", "MIRROR"),
        "metal": ("METAL_VERTEX", "METAL"),
        "drop": ("DROP_VERTEX", "DROP"),
        "glow": ("SceneShaders.FULL_VERTEX", "GLOW"),
        "picture": ("PICTURE_VERTEX", "PICTURE"),
    },
    "Crazy": COPY | ROOM | EYES | {
        "face": ("FACE_VERTEX", "FACE"),
    },
    "Rage": COPY | ROOM | {
        "rows": ("SceneShaders.FULL_VERTEX", "LiveShaders.LIGHT_ROWS"),
        "head": ("LiveShaders.HEAD_VERTEX", "LiveShaders.HEAD"),
        "face": ("FACE_VERTEX", "FACE"),
        "teeth": ("TEETH_VERTEX", "TEETH"),
        "shade": ("RageSmokeShaders.SHADE_VERTEX", "RageSmokeShaders.SHADE"),
        "smoke": ("RageSmokeShaders.SMOKE_VERTEX", "RageSmokeShaders.SMOKE"),
        "ring": ("RageSmokeShaders.RING_VERTEX", "RageSmokeShaders.RING"),
        "horn": ("RageHornShaders.HORN_VERTEX", "RageHornShaders.HORN"),
        "picture": ("SceneShaders.FULL_VERTEX", "PICTURE"),
        "bit": ("RageSmokeShaders.BIT_VERTEX", "RageSmokeShaders.BIT"),
    },
    "Cry": COPY | ROOM | {
        "rows": ("SceneShaders.FULL_VERTEX", "LiveShaders.LIGHT_ROWS"),
        "mirror": ("LiveShaders.MIRROR_VERTEX", "MIRROR"),
        "head": ("LiveShaders.HEAD_VERTEX", "LiveShaders.HEAD"),
        "folds": ("FACE_VERTEX", "FOLDS"),
        "blob": ("BLOB_VERTEX", "BLOB"),
        "picture": ("FACE_VERTEX", "PICTURE"),
        "drop": ("DROP_VERTEX", "DROP"),
    },
    "Tipsy": COPY | ROOM | EYES | {
        "rows": ("SceneShaders.FULL_VERTEX", "ROWS"),
        "face": ("FACE_VERTEX", "FACE"),
        "bubbles": ("SceneShaders.FULL_VERTEX", "BUBBLES"),
        "fleck": ("FLECK_VERTEX", "FLECK"),
    },
}
NUMBERS = {"float": 1, "int": 1, "vec2": 2, "vec3": 3, "vec4": 4}
UNIFORM = re.compile(r"\buniform\s+(\w+)\s+([^;(){}]+);")
FLAT = re.compile(r"\bgl_Position=vec4\([^;]*,\s*0,\s*1\);")
VARYING = re.compile(r"(layout\(location=(\d+)\)\s*)?\b(flat\s+)?(in|out)\s+(\w+)\s+([^;(){}]+);")
FUNCTION = re.compile(r"\b(?:float|int|bool|void|[iu]?vec[234]|mat[234]|[A-Z]\w*)\s+(\w+)\s*\([^;{}()]*\)\s*\{")

# имена из библиотеки Metal, с которыми наша функция спорит: spirv-cross их не переименует, а сборка упадёт только на Маке
TAKEN = set("""access address bias compare_func component coord distance_squared fast filter fract gather gradient2d half length_squared level
    lod_clamp lod_options max_anisotropy min_lod_clamp mip_filter offset packed_float3 pixel position precise r_address read s_address sample
    sampler saturate select size sincos t_address texture write""".split())

here = pathlib.Path(__file__).resolve().parent
common = here / "src/commonMain/kotlin/n7/bondcast/faces"
ios = here / "src/iosMain/kotlin/n7/bondcast/faces"


# ---------- тексты из Kotlin

def number(place):
    """Число по имени вида VomitFilm.TILE, как его вставит в строку Kotlin."""
    owner, name = place.split(".")
    for file in sorted(common.glob("*.kt")):
        text = file.read_text("utf-8")
        start = re.search(rf"\b(class|object) {owner}\b", text)
        found = start and re.search(rf"\bconst val {name} = (-?[\d.]+)$", text[start.end():], re.M)
        if found:
            return float(found[1]) if "." in found[1] else int(found[1])
    raise SystemExit(f"не нашлось число {place}")


def filled(match):
    result = 1
    for part in match[1].split("*"):
        part = part.strip()
        result *= int(part) if part.isdigit() else number(part)
    return str(result)


class Texts:
    """Все тексты из *Shaders.kt. Имя вида SceneShaders.NOISE; своё у объекта — и без него."""

    PART = r'(?:"""[\s\S]*?"""|"(?:[^"\\]|\\.)*"|[\w.]+)'

    def __init__(self):
        self.sources, self.headers, self.used = {}, {}, set()
        for file in sorted(common.glob("*Shaders.kt")):
            code, owner = file.read_text("utf-8"), file.stem
            for name, value in re.findall(rf"\bconst val (\w+) =\s*({self.PART}(?:\s*\+\s*{self.PART})*)", code):
                self.sources[f"{owner}.{name}"] = value
            header = re.search(rf"fun header\(isLight: Boolean\): String = ([\w.]+) \+\s*if \(isLight\) ({self.PART}) else ({self.PART})\n", code)
            if header:
                self.headers[owner] = header.groups()

    def of(self, name, owner):
        """@param owner чей это объект, если [name] без имени объекта"""
        full = name if "." in name else f"{owner}.{name}"
        self.used.add(full)
        return self.value(self.sources[full], full.partition(".")[0])

    def value(self, source, owner):
        return "".join(self.piece(piece, owner) for piece in re.findall(self.PART, source))

    def piece(self, piece, owner):
        if piece.startswith('"""'):
            return re.sub(r"\$\{([^}]*)\}", filled, piece[3:-3])
        return piece[1:-1].replace("\\n", "\n") if piece.startswith('"') else self.of(piece, owner)

    def header(self, owner):
        """Начало для полного вида и для простого."""
        if owner not in self.headers:
            return {is_light: self.of("HEADER", owner) for is_light in (False, True)}
        always, light, full = (self.value(source, owner) for source in self.headers[owner])
        return {False: always + full, True: always + light}


def fingerprint(texts):
    """FNV-1a, 64 бита: столько же считает MetalTextsTest."""
    result = 0xcbf29ce484222325
    for byte in "".join(texts).encode("ascii"):
        result = (result ^ byte) * 0x100000001b3 & 0xffffffffffffffff
    return result


# ---------- правки, без которых перевод неверен

def names(listed):
    return [name.strip() for name in listed.split(",")]


def places_of_varyings(vertex):
    """Места переменных между ступенями — по имени: по порядку объявления у picture и drop они перепутались бы."""
    places, free = {}, 0
    for _, _, _, way, _, listed in VARYING.findall(vertex):
        for full in names(listed) if way == "out" else []:
            name, _, size = full.rstrip("]").partition("[")
            places[name] = free
            free += int(size or 1)
    return places


def step_down(match):
    """smoothstep с краями наоборот: чем он кончится, языки не обещают, поэтому считаем сами."""
    return "stepDown(" + match[1] if float(match[2]) > float(match[3]) else match[0]


STEP_DOWN = "float stepDown(float a, float b, float x){ float t=clamp((x-a)/(b-a),0.,1.); return t*t*(3.-2.*t); }\n"


def adapt(text, header, is_vertex, places):
    """Текст под glslc. Возвращает его, имена текстур и атрибуты вершин."""
    textures, fields, attributes = [], [], []

    def uniform(match):
        kind, listed = match[1], names(match[2])
        if kind != "sampler2D":
            assert kind in NUMBERS, kind
            fields.extend(f"{kind} {name};" for name in listed)
            return ""
        first = len(textures)
        textures.extend(listed)
        return " ".join(f"layout(binding={first + i}) uniform sampler2D {name};" for i, name in enumerate(listed))

    def varying(match):
        _, place, flat, way, kind, listed = match.groups()
        result = []
        for name in names(listed):
            if is_vertex and way == "in":
                attributes.append((name, int(place), NUMBERS[kind]))
                at = place
            elif not is_vertex and way == "out":
                at = place or 0
            else:
                at = places[name.partition("[")[0]]
            result.append(f"layout(location={at}) {flat or ''}{way} {kind} {name};")
        return " ".join(result)

    taken = TAKEN.intersection(FUNCTION.findall(text))
    assert not taken, f"функции с именами из Metal: {sorted(taken)}"
    text = VARYING.sub(varying, UNIFORM.sub(uniform, text))
    text = re.sub(r"\bsmoothstep\(((-?[\d.]+), *(-?[\d.]+),)", step_down, text)
    if "stepDown(" in text:
        text = STEP_DOWN + text
    # у отдельных uniform номера буферов выходят за предел Metal, поэтому все в одном блоке
    block = "layout(std140, binding=0) uniform Numbers { " + " ".join(fields) + " };\n" if fields else ""
    assert header.startswith("#version 300 es\n")
    return header.replace("300 es", "310 es", 1) + block + text, textures, attributes


# ---------- перевод

def run(*command):
    done = subprocess.run([str(part) for part in command], stdout=subprocess.PIPE, stderr=subprocess.PIPE, encoding="utf-8")
    if done.returncode:
        raise SystemExit(f"{' '.join(map(str, command))}\n{done.stderr}")
    return done.stdout


def camel(name):
    first, *rest = name.lower().split("_")
    return first + "".join(part.capitalize() for part in rest)


def translate(tools, folder, name, text, header, is_vertex, places):
    """Одна ступень: текст Metal и всё, что нужно, чтобы передать ей числа и картинки."""
    glsl, textures, attributes = adapt(text, header, is_vertex, places)
    source, spirv = folder / "stage.glsl", folder / "stage.spv"
    source.write_text(glsl, "ascii")
    kind = "vert" if is_vertex else "frag"
    run(tools.glslc, f"-fshader-stage={kind}", "--target-env=opengl", source, "-o", spirv)
    # одноимённую функцию в библиотеке Metal не заденет
    entry = camel(name) if is_vertex else camel(name) + "Fragment"
    msl = run(
        tools.spirv_cross, spirv, "--msl", "--msl-version", "20300", "--msl-ios", "--msl-decoration-binding",
        "--rename-entry-point", "main", entry, kind, *(["--flip-vert-y"] if is_vertex else []),
        # глубина у GL от −1 до 1, а у Metal от нуля. Где её нет, z — ноль, и он годится обоим
        *(["--fixup-clipspace"] if is_vertex and not FLAT.search(text) else []),
    )
    seen = json.loads(run(tools.spirv_cross, spirv, "--reflect"))
    signature = re.search(rf"\b{entry}\((.*)\)\n\{{", msl)[1]

    fields, size = [], 0
    for block in seen.get("ubos", []):
        # с запасом до 16: Metal округляет размер структуры и меньшего буфера не примет
        size = (block["block_size"] + 15) // 16 * 16
        assert re.search(r"constant Numbers& \w* ?\[\[buffer\(0\)\]\]", signature), signature
        for field in seen["types"][block["type"]]["members"]:
            count = field.get("array", [1])[0]
            fields.append((field["name"], field["offset"], NUMBERS[field["type"]], count, field.get("array_stride", 0)))
    assert signature.count("[[buffer(") == len(seen.get("ubos", [])) <= 1, signature

    def slots(pattern):
        found = {}
        for texture in textures:
            place = re.search(pattern.format(texture), signature)
            if place:
                found[texture] = int(place[1])
        return found

    pictures = slots(r"texture2d<float> {0} \[\[texture\((\d+)\)\]\]")
    samplers = slots(r"sampler {0}Smplr \[\[sampler\((\d+)\)\]\]")
    assert len(pictures) == signature.count("[[texture(") and len(samplers) == signature.count("[[sampler("), signature
    # бывает и ненужная: объявлена в общем куске, а здесь её не читают
    for texture in set(textures) - set(pictures):
        assert not re.search(rf"\b{texture}\b", msl), f"{name}: потерялась текстура {texture}"
    outputs = 0 if is_vertex else len(seen["outputs"])
    assert '"""' not in msl and "$" not in msl and msl.isascii()
    return entry, msl.strip() + "\n", size, tuple(fields), tuple(pictures.items()), tuple(samplers.items()), tuple(attributes), outputs


# ---------- запись

def snake(value):
    return re.sub(r"([A-Z])", r"_\1", value).upper()


def slots_of(slots):
    return "mapOf(" + ", ".join(f'"{name}" to {place}' for name, place in slots) + ")"


def write_stage(value, stage):
    entry, msl, size, fields, textures, samplers, attributes, outputs = stage
    lines = [f"text = {snake(value)},", f'entry = "{entry}",']
    if fields:
        lines += [f"size = {size},", "numbers = mapOf("]
        for name, offset, numbers, count, stride in fields:
            array = f", count = {count}, stride = {stride}" if count > 1 else ""
            lines.append(f'    "{name}" to MetalNumbers({offset}, {numbers}{array}),')
        lines.append("),")
    if textures:
        lines.append(f"textures = {slots_of(textures)},")
    if samplers:
        lines.append(f"samplers = {slots_of(samplers)},")
    if attributes:
        listed = ", ".join(f'MetalAttribute("{name}", {place}, {numbers})' for name, place, numbers in attributes)
        lines.append(f"attributes = listOf({listed}),")
    if outputs > 1:
        lines.append(f"outputs = {outputs},")
    body = "".join(f"        {line}\n" for line in lines)
    return f'\n    private const val {snake(value)} = """{msl}"""\n\n    private val {value} = MetalStage(\n{body}    )\n'


def write_kit(tools, folder, kit, texts):
    owner, programs = f"{kit}Shaders", KITS[kit]
    stages = {}  # перевод → имя в Kotlin: одинаковые не повторяем
    made = {False: [], True: []}
    for is_light, header in texts.header(owner).items():
        for program, pair in programs.items():
            vertex, fragment = (texts.of(name, owner) for name in pair)
            places = places_of_varyings(vertex)
            used = []
            for name, text, is_vertex in (pair[0], vertex, True), (pair[1], fragment, False):
                assert text.isascii(), name
                stage = translate(tools, folder, name.rpartition(".")[2], text, header, is_vertex, places)
                used.append(stages.setdefault(stage, stage[0] + ("Light" if is_light else "")))
            made[is_light].append((program, *used, fingerprint([header, vertex, header, fragment])))
    assert len(set(stages.values())) == len(stages), "одно имя у разных текстов"

    out = [
        "package n7.bondcast.faces\n\n",
        f"/**\n * [{owner}] на языке Metal. Собирает feature/faces/metal.py, руками не править.\n */\n",
        f"internal object {kit}MetalShaders {{\n\n",
        "    /** Программы по именам, те же имена, что на Android. */\n",
        "    fun programs(isLight: Boolean): Map<String, MetalProgram> = if (isLight) light else full\n",
    ]
    out += [write_stage(value, stage) for stage, value in stages.items()]
    for value, listed in ("full", made[False]), ("light", made[True]):
        out.append(f"\n    private val {value} = mapOf(\n")
        for program, vertex, fragment, mark in listed:
            out.append(f'        "{program}" to MetalProgram({vertex}, {fragment}, 0x{mark:016x}uL),\n')
        out.append("    )\n")
    out.append("}\n")
    target = ios / f"{kit}MetalShaders.kt"
    target.write_bytes("".join(out).encode("utf-8"))
    print(f"{target}: текстов {len(stages)}, {sum(len(stage[1]) for stage in stages)} знаков")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--glslc", required=True)
    parser.add_argument("--spirv-cross", required=True)
    tools = parser.parse_args()
    texts = Texts()
    with tempfile.TemporaryDirectory() as folder:
        for kit in KITS:
            write_kit(tools, pathlib.Path(folder), kit, texts)
    lost = set(texts.sources) - texts.used
    assert not lost, f"тексты есть, а программ с ними нет: {sorted(lost)}"


main()
