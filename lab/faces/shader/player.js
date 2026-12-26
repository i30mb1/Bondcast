// Проигрывает запись RecordGpu.kt в WebGL2 теми же вызовами, что GlArtGpu.kt; строки записи — там же.
export function player(gl, camera, floats, W, H) {
  const all = new Map() // номер → программа, картинка, поток
  const textures = new Map([['camera', camera]])
  const nothing = gl.createVertexArray()
  let program = null

  const slice = ([from, size]) => floats.subarray(from, from + size)
  const clip = cut => {
    if (cut) gl.scissor(...cut)
    cut ? gl.enable(gl.SCISSOR_TEST) : gl.disable(gl.SCISSOR_TEST)
  }
  const turn = (state, isOn) => isOn ? gl.enable(state) : gl.disable(state)
  const inner = {BYTES: gl.RGBA8, HALF: gl.RGBA16F}

  function texture(id, width, height, format, levels, wrap) {
    const t = gl.createTexture()
    gl.activeTexture(gl.TEXTURE0)
    gl.bindTexture(gl.TEXTURE_2D, t)
    gl.texStorage2D(gl.TEXTURE_2D, levels, format, width, height)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, levels > 1 ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, wrap)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, wrap)
    textures.set(id, t)
    return t
  }

  function compile(name, header, vertex, fragment) {
    const id = gl.createProgram()
    for (const [type, text] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
      const s = gl.createShader(type)
      gl.shaderSource(s, header + text)
      gl.compileShader(s)
      if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(`${name}: ${gl.getShaderInfoLog(s)}`)
      gl.attachShader(id, s)
    }
    gl.linkProgram(id)
    if (!gl.getProgramParameter(id, gl.LINK_STATUS)) throw new Error(`${name}: ${gl.getProgramInfoLog(id)}`)
    const places = {}
    for (let i = 0; i < gl.getProgramParameter(id, gl.ACTIVE_UNIFORMS); i++) {
      const {name: full} = gl.getActiveUniform(id, i)
      places[full.replace('[0]', '')] = gl.getUniformLocation(id, full)
    }
    return {id, places}
  }

  function blend(how, share) {
    turn(gl.BLEND, how !== 'NONE')
    gl.blendEquation(how === 'MAX' ? gl.MAX : gl.FUNC_ADD)
    if (how === 'ADD' || how === 'MAX') gl.blendFunc(gl.ONE, gl.ONE)
    if (how === 'MIX') gl.blendFunc(gl.CONSTANT_ALPHA, gl.ONE_MINUS_CONSTANT_ALPHA)
    if (how === 'MIX') gl.blendColor(0, 0, 0, share)
    if (how === 'OVER') gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ZERO, gl.ONE)
    if (how === 'LAYER') gl.blendFuncSeparate(gl.ONE, gl.ONE_MINUS_SRC_ALPHA, gl.ZERO, gl.ONE)
    if (how === 'PAINT') gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA)
    if (how === 'GLOW') gl.blendFuncSeparate(gl.ONE, gl.ONE_MINUS_SRC_COLOR, gl.ZERO, gl.ONE)
  }

  const clear = (image, color) => { for (let i = 0; i < image.names.length; i++) gl.clearBufferfv(gl.COLOR, i, color) }
  function bind(image) {
    gl.bindFramebuffer(gl.FRAMEBUFFER, image.drawn)
    gl.viewport(0, 0, image.width, image.height)
  }
  /** Проход кончился: у сглаженной картинки свести пробы. */
  let smooth = null
  function close() {
    if (!smooth) return
    gl.bindFramebuffer(gl.READ_FRAMEBUFFER, smooth.drawn)
    gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, smooth.frame)
    gl.blitFramebuffer(0, 0, smooth.width, smooth.height, 0, 0, smooth.width, smooth.height, gl.COLOR_BUFFER_BIT, gl.NEAREST)
    smooth = null
  }
  function mipmaps(image) {
    gl.activeTexture(gl.TEXTURE0)
    for (const t of image.names) {
      gl.bindTexture(gl.TEXTURE_2D, t)
      gl.generateMipmap(gl.TEXTURE_2D)
    }
  }

  const does = {
    clip() {},
    program(id, name, header, vertex, fragment, blend, isDeep, isOneSided) {
      all.set(id, {...compile(name, header, vertex, fragment), blend, isDeep, isOneSided})
    },
    target(id, name, width, height, formats, isMipmapped, hasDepth, isRepeated, isSmooth) {
      const image = {width, height, names: [], frame: gl.createFramebuffer(), hasDepth, isSmooth}
      gl.bindFramebuffer(gl.FRAMEBUFFER, image.frame)
      const levels = isMipmapped ? Math.floor(Math.log2(Math.max(width, height))) + 1 : 1
      formats.forEach((format, i) => {
        const t = texture(i ? `${id}-2` : `${id}`, width, height, inner[format], levels, isRepeated ? gl.REPEAT : gl.CLAMP_TO_EDGE)
        image.names.push(t)
        gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0 + i, gl.TEXTURE_2D, t, 0)
      })
      gl.drawBuffers(image.names.map((_, i) => gl.COLOR_ATTACHMENT0 + i))
      const attach = (place, format) => {
        gl.bindRenderbuffer(gl.RENDERBUFFER, gl.createRenderbuffer())
        gl.renderbufferStorageMultisample(gl.RENDERBUFFER, isSmooth ? 4 : 0, format, width, height)
        gl.framebufferRenderbuffer(gl.FRAMEBUFFER, place, gl.RENDERBUFFER, gl.getParameter(gl.RENDERBUFFER_BINDING))
      }
      image.drawn = image.frame
      if (isSmooth) {
        gl.bindFramebuffer(gl.FRAMEBUFFER, image.drawn = gl.createFramebuffer())
        attach(gl.COLOR_ATTACHMENT0, inner[formats[0]])
      }
      if (hasDepth) attach(gl.DEPTH_ATTACHMENT, gl.DEPTH_COMPONENT24)
      if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error(`в ${name} рисовать нельзя`)
      clip(null)
      clear(image, [0, 0, 0, 0])
      if (isMipmapped) mipmaps(image)
      all.set(id, image)
    },
    tile(id, side, levels) {
      texture(`${id}`, side, side, gl.RGBA16F, levels.length, gl.REPEAT)
      levels.forEach((l, i) => gl.texSubImage2D(gl.TEXTURE_2D, i, 0, 0, side >> i, side >> i, gl.RGBA, gl.FLOAT, slice(l)))
    },
    table(id, width, height, data) {
      texture(`${id}`, width, height, gl.RGBA16F, 1, gl.CLAMP_TO_EDGE)
      gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, width, height, gl.RGBA, gl.FLOAT, slice(data))
    },
    picture(id, width, height, [from, size], levels) {
      texture(`${id}`, width, height, gl.RGBA8, levels, gl.CLAMP_TO_EDGE)
      gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, width, height, gl.RGBA, gl.UNSIGNED_BYTE, new Uint8Array(floats.buffer, from * 4, size * 4))
      if (levels > 1) gl.generateMipmap(gl.TEXTURE_2D)
    },
    vertices(id, parts, isCopied, triangles) {
      const vertices = gl.createVertexArray()
      const buffer = gl.createBuffer()
      gl.bindVertexArray(vertices)
      gl.bindBuffer(gl.ARRAY_BUFFER, buffer)
      const stride = parts.reduce((a, b) => a + b, 0) * 4
      let offset = 0
      parts.forEach((size, i) => {
        gl.enableVertexAttribArray(i)
        gl.vertexAttribPointer(i, size, gl.FLOAT, false, stride, offset)
        if (isCopied) gl.vertexAttribDivisor(i, 1)
        offset += size * 4
      })
      if (triangles) {
        gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, gl.createBuffer())
        gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(triangles), gl.STATIC_DRAW)
      }
      gl.bindVertexArray(null)
      all.set(id, {vertices, buffer, isCopied, count: triangles?.length ?? 0})
    },
    fill(id, count, data) {
      gl.bindBuffer(gl.ARRAY_BUFFER, all.get(id).buffer)
      gl.bufferData(gl.ARRAY_BUFFER, slice(data), gl.STATIC_DRAW)
    },
    release(id) {
      const image = all.get(id)
      image.names.forEach(t => gl.deleteTexture(t))
      gl.deleteFramebuffer(image.frame)
    },
    begin() {
      gl.depthMask(true)
      gl.depthFunc(gl.LESS)
      gl.frontFace(gl.CW)
      gl.cullFace(gl.BACK)
    },
    end() {
      close()
      for (const s of [gl.BLEND, gl.SCISSOR_TEST, gl.DEPTH_TEST, gl.CULL_FACE]) gl.disable(s)
      gl.blendEquation(gl.FUNC_ADD)
      gl.bindVertexArray(null)
    },
    open(id, start, color) {
      close()
      program = null
      clip(null)
      if (id < 0) {
        gl.bindFramebuffer(gl.FRAMEBUFFER, null)
        gl.viewport(0, 0, W, H)
        return
      }
      const image = all.get(id)
      bind(image)
      // «закроем целиком»: не закрыл — на телефоне будет мусор, здесь — розовое
      if (start === 'OVERWRITE') clear(image, [1, 0, 1, 1])
      if (start === 'CLEAR') clear(image, color)
      if (image.hasDepth) gl.clearBufferfv(gl.DEPTH, 0, [1])
      if (image.isSmooth) smooth = image
    },
    clear(id, cut) {
      close()
      bind(all.get(id))
      clip(cut)
      clear(all.get(id), [0, 0, 0, 0])
      clip(null)
    },
    use(id, share) {
      program = all.get(id)
      gl.useProgram(program.id)
      blend(program.blend, share)
      turn(gl.DEPTH_TEST, program.isDeep)
      turn(gl.CULL_FACE, program.isOneSided)
    },
    texture(name, unit, id) {
      gl.activeTexture(gl.TEXTURE0 + unit)
      gl.bindTexture(gl.TEXTURE_2D, textures.get(id))
      gl.uniform1i(program.places[name] ?? null, unit)
    },
    int(name, values) {
      gl.uniform1iv(program.places[name] ?? null, values)
    },
    float(name, size, values) {
      gl[`uniform${size}fv`](program.places[name] ?? null, values)
    },
    full(cut) {
      gl.bindVertexArray(nothing)
      clip(cut)
      gl.drawArrays(gl.TRIANGLES, 0, 3)
    },
    draw(id, count, data) {
      const s = all.get(id)
      clip(null)
      gl.bindVertexArray(s.vertices)
      if (data) {
        gl.bindBuffer(gl.ARRAY_BUFFER, s.buffer)
        gl.bufferData(gl.ARRAY_BUFFER, slice(data), gl.DYNAMIC_DRAW)
      }
      if (s.count) gl.drawElements(gl.TRIANGLES, s.count, gl.UNSIGNED_SHORT, 0)
      else if (s.isCopied) gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, count)
      else gl.drawArrays(gl.TRIANGLES, 0, count)
    },
    mipmaps(id) {
      close()
      mipmaps(all.get(id))
    },
  }
  return ([call, ...values]) => {
    if (!does[call]) throw new Error('неизвестная строка ' + call)
    does[call](...values)
  }
}
