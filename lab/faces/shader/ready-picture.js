// Читает готовую картинку, которую записал smoke.mjs; порядок байтов — там. То же на телефоне делает ReadyPicture.kt.
export async function readPicture(address) {
  const file = await (await fetch(address)).arrayBuffer()
  const head = new DataView(file)
  const width = head.getUint16(0, true)
  const height = head.getUint16(2, true)
  const band = head.getUint16(4, true)
  const levels = head.getUint8(6)
  const pixels = new Uint8Array(width * height * 4)
  let from = 8
  for (let bottom = 0; bottom < height; bottom += band) {
    const size = head.getUint32(from, true)
    const plain = new Uint8Array(await new Response(new Blob([file.slice(from + 4, from + 4 + size)]).stream().pipeThrough(new DecompressionStream('deflate'))).arrayBuffer())
    from += 4 + size
    let at = 0
    for (let y = bottom; y < Math.min(bottom + band, height); y++) for (let c = 0; c < 4; c++) for (let x = 0; x < width; x++) {
      const o = (y * width + x) * 4 + c
      pixels[o] = (x ? pixels[o - 4] : 0) + (y ? pixels[o - width * 4] : 0) >> 1
      pixels[o] += plain[at++]
    }
  }
  for (let i = 0; i < pixels.length; i++) pixels[i] = Math.floor((pixels[i] * 255 + (levels >> 1)) / levels)
  return {width, height, pixels}
}
