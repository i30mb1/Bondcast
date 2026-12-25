"""Перевести шейдеры VomitShaders.kt на язык Metal: получается VomitMetalShaders.kt для iPhone.

python3 feature/faces/metal.py --glslc ПУТЬ --spirv-cross ПУТЬ

Запускать после каждой правки VomitShaders.kt; забыл — упадёт VomitMetalShadersTest.
glslc — из Android NDK 29: ndk/29.0.14206865/shader-tools/<система>/glslc.
spirv-cross — https://github.com/KhronosGroup/SPIRV-Cross, тег vulkan-sdk-1.4.370.0: на Маке make, на Windows cmake.
"""
import argparse, json, pathlib, re, subprocess, tempfile

# вершинный и фрагментный текст каждой программы; те же пары — в VomitMetalShadersTest.kt
PROGRAMS = {
    "copy": ("FULL_VERTEX", "COPY"),
    "room": ("FULL_VERTEX", "ROOM"),
    "light": ("FULL_VERTEX", "LIGHT"),
    "film": ("FULL_VERTEX", "FILM"),
    "dab": ("DAB_VERTEX", "DAB"),
    "mask": ("MASK_VERTEX", "MASK"),
    "segment": ("SEGMENT_VERTEX", "SEGMENT"),
    "skin": ("SKIN_VERTEX", "SKIN"),
    "surface": ("FULL_VERTEX", "SURFACE"),
    "blur": ("FULL_VERTEX", "BLUR"),
    "picture": ("PICTURE_VERTEX", "PICTURE"),
    "drop": ("DROP_VERTEX", "DROP"),
}
NUMBERS = {"float": 1, "int": 1, "vec2": 2, "vec3": 3, "vec4": 4}
UNIFORM = re.compile(r"\buniform\s+(\w+)\s+([^;(){}]+);")
VARYING = re.compile(r"(layout\(location=(\d+)\)\s*)?\b(flat\s+)?(in|out)\s+(\w+)\s+([^;(){}]+);")

here = pathlib.Path(__file__).resolve().parent
common = here / "src/commonMain/kotlin/n7/bondcast/faces"
target = here / "src/iosMain/kotlin/n7/bondcast/faces/VomitMetalShaders.kt"


# ---------- тексты из Kotlin

def number(place):
    """Число по имени вида VomitFilm.TILE."""
    owner, name = place.split(".")
    for file in sorted(common.glob("*.kt")):
        text = file.read_text("utf-8")
        start = re.search(rf"\b(class|object) {owner}\b", text)
        found = start and re.search(rf"\bconst val {name} = (\d+)\b", text[start.end():])
        if found:
            return int(found[1])
    raise SystemExit(f"не нашлось число {place}")


def filled(match):
    result = 1
    for part in match[1].split("*"):
        part = part.strip()
        result *= int(part) if part.isdigit() else number(part)
    return str(result)


def read_shaders():
    """Все тексты VomitShaders.kt и начало: для полного вида и для простого."""
    code = (common / "VomitShaders.kt").read_text("utf-8")
    texts = {}
    part = r'(?:"""[\s\S]*?"""|\w+)'
    for name, value in re.findall(rf"\bconst val (\w+) =\s*({part}(?:\s*\+\s*{part})*)", code):
        texts[name] = "".join(
            re.sub(r"\$\{([^}]*)\}", filled, piece[3:-3]) if piece.startswith('"""') else texts[piece]
            for piece in re.findall(part, value)
        )
    lines = re.findall(r'"((?:[^"\\]|\\.)*)"', re.search(r"fun header\([\s\S]*?\n\n", code)[0])
    assert len(lines) == 3, "начало шейдера записано иначе, поправь read_shaders"
    always, light, full = (line.replace("\\n", "\n") for line in lines)
    used = {name for pair in PROGRAMS.values() for name in pair}
    public = set(re.findall(r"^    const val (\w+)", code, re.M))
    assert used == public, f"программы и тексты разошлись: {sorted(used ^ public)}"
    assert all(text.isascii() for text in texts.values())
    return texts, {False: always + full, True: always + light}


def fingerprint(texts):
    """FNV-1a, 64 бита: столько же считает VomitMetalShadersTest."""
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

    text = VARYING.sub(varying, UNIFORM.sub(uniform, text))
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
    assert list(pictures) == textures, f"{name}: лишняя текстура {set(textures) - set(pictures)}"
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


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--glslc", required=True)
    parser.add_argument("--spirv-cross", required=True)
    tools = parser.parse_args()
    texts, headers = read_shaders()

    stages = {}  # перевод → имя в Kotlin: одинаковые не повторяем
    programs = {False: [], True: []}
    with tempfile.TemporaryDirectory() as folder:
        for is_light, header in headers.items():
            for program, (vertex, fragment) in PROGRAMS.items():
                places = places_of_varyings(texts[vertex])
                used = []
                for name, is_vertex in (vertex, True), (fragment, False):
                    stage = translate(tools, pathlib.Path(folder), name, texts[name], header, is_vertex, places)
                    used.append(stages.setdefault(stage, stage[0] + ("Light" if is_light else "")))
                mark = fingerprint([header, texts[vertex], header, texts[fragment]])
                programs[is_light].append((program, *used, mark))
    assert len(set(stages.values())) == len(stages), "одно имя у разных текстов"

    out = [
        "package n7.bondcast.faces\n\n",
        "/**\n * [VomitShaders] на языке Metal. Собирает feature/faces/metal.py, руками не править.\n */\n",
        "internal object VomitMetalShaders {\n\n",
        "    /** Программы по именам, те же имена, что на Android. */\n",
        "    fun programs(isLight: Boolean): Map<String, MetalProgram> = if (isLight) light else full\n",
    ]
    out += [write_stage(value, stage) for stage, value in stages.items()]
    for value, listed in ("full", programs[False]), ("light", programs[True]):
        out.append(f"\n    private val {value} = mapOf(\n")
        for program, vertex, fragment, mark in listed:
            out.append(f'        "{program}" to MetalProgram({vertex}, {fragment}, 0x{mark:016x}uL),\n')
        out.append("    )\n")
    out.append("}\n")
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes("".join(out).encode("utf-8"))
    print(f"{target}: текстов {len(stages)}, {sum(len(stage[1]) for stage in stages)} знаков")


main()
