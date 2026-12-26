// Читает рог, который записал horn.mjs; порядок байтов — там. То же на телефоне делает RageHorn.kt.
const REACH = 1.2

/** @return {vertices — по девять чисел: место, нормаль, точка на картинке, доля длины; triangles — номера} */
export async function readHorn(address) {
  const file = await (await fetch(address)).arrayBuffer()
  const head = new DataView(file)
  const count = head.getUint16(0, true)
  const vertices = new Float32Array(count * 9)
  const triangles = new Uint16Array(head.getUint16(2, true) * 3)
  const packed = file.slice(8, 8 + head.getUint32(4, true))
  const plain = new Uint8Array(await new Response(new Blob([packed]).stream().pipeThrough(new DecompressionStream('deflate'))).arrayBuffer())
  let from = 0
  const words = (n, put) => {
    let last = 0
    for (let k = 0; k < n; k++) put(k, (last = last + plain[from + k] + (plain[from + n + k] << 8) << 16 >> 16))
    from += n * 2
  }
  const column = c => words(count, (k, x) => { vertices[k * 9 + c] = x / 32767 * REACH })
  for (const c of [0, 1, 2]) column(c)
  for (const c of [3, 4, 5]) {
    let last = 0
    for (let k = 0; k < count; k++) vertices[k * 9 + c] = ((last = last + plain[from + k] & 255) << 24 >> 24) / 127
    from += count
  }
  for (const c of [6, 7, 8]) column(c)
  words(triangles.length, (k, x) => { triangles[k] = x })
  return {vertices, triangles}
}
