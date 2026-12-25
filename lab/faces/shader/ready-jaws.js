// Читает челюсти, которые записал jaws.mjs; порядок байтов — там. То же на телефоне делает RageJaws.kt.
const REACH = .6

/** @return две подробные челюсти и две грубые, нижняя первой: {vertices — по десять чисел, triangles — номера} */
export async function readJaws(address) {
  const file = await (await fetch(address)).arrayBuffer()
  const jaws = []
  for (let from = 0; from < file.byteLength; from = jaws.at(-1).end) jaws.push(await readJaw(file, from))
  return jaws
}

async function readJaw(file, start) {
  const head = new DataView(file, start)
  const count = head.getUint16(0, true)
  const vertices = new Float32Array(count * 10)
  const triangles = new Uint16Array(head.getUint16(2, true) * 3)
  const end = start + 8 + head.getUint32(4, true)
  const packed = file.slice(start + 8, end)
  const plain = new Uint8Array(await new Response(new Blob([packed]).stream().pipeThrough(new DecompressionStream('deflate'))).arrayBuffer())
  let from = 0
  const words = (n, put) => {
    let last = 0
    for (let k = 0; k < n; k++) put(k, (last = last + plain[from + k] + (plain[from + n + k] << 8) << 16 >> 16))
    from += n * 2
  }
  const bytes = put => {
    let last = 0
    for (let k = 0; k < count; k++) put(k, (last = last + plain[from + k] & 255))
    from += count
  }
  for (let c = 0; c < 3; c++) words(count, (k, x) => { vertices[k * 10 + c] = x / 32767 * REACH })
  for (let c = 3; c < 6; c++) bytes((k, x) => { vertices[k * 10 + c] = (x << 24 >> 24) / 127 })
  for (let c = 6; c < 10; c++) bytes((k, x) => { vertices[k * 10 + c] = c === 7 ? x : x / 255 })
  words(triangles.length, (k, x) => { triangles[k] = x })
  return {vertices, triangles, end}
}
