// Handcrafted, low-poly furniture for the floorplan preview.
// Dimensions are in the same units as the floorplan canvas; the origin is the floor center.
export function buildFloorplanFurniture(THREE, catalogId, w, h, d) {
  const root = new THREE.Group()
  root.userData.floorplanProcedural = true
  root.userData.catalogId = catalogId

  const boxGeo = new THREE.BoxGeometry(1, 1, 1)
  const sphereGeo = new THREE.SphereGeometry(1, 16, 12)
  const cylinderGeo = new THREE.CylinderGeometry(1, 1, 1, 20)
  const taperedGeo = new THREE.CylinderGeometry(0.82, 1, 1, 16)
  const torusGeo = new THREE.TorusGeometry(1, 0.075, 8, 32)
  const roundShape = new THREE.Shape()
  const r = 0.1
  roundShape.moveTo(-0.5 + r, -0.5)
  roundShape.lineTo(0.5 - r, -0.5)
  roundShape.quadraticCurveTo(0.5, -0.5, 0.5, -0.5 + r)
  roundShape.lineTo(0.5, 0.5 - r)
  roundShape.quadraticCurveTo(0.5, 0.5, 0.5 - r, 0.5)
  roundShape.lineTo(-0.5 + r, 0.5)
  roundShape.quadraticCurveTo(-0.5, 0.5, -0.5, 0.5 - r)
  roundShape.lineTo(-0.5, -0.5 + r)
  roundShape.quadraticCurveTo(-0.5, -0.5, -0.5 + r, -0.5)
  const roundedGeo = new THREE.ExtrudeGeometry(roundShape, {
    depth: 1, steps: 1, curveSegments: 4, bevelEnabled: true,
    bevelSegments: 2, bevelSize: 0.018, bevelThickness: 0.018,
  })
  roundedGeo.translate(0, 0, -0.5)
  roundedGeo.computeVertexNormals()

  const part = (geometry, sx, sy, sz, x, y, z, role = 'primary', color = '') => {
    const mesh = new THREE.Mesh(geometry, null)
    mesh.position.set(x, y, z)
    mesh.scale.set(sx, sy, sz)
    mesh.castShadow = true
    mesh.receiveShadow = true
    mesh.userData.floorplanPart = role
    if (color) mesh.userData.floorplanPartColor = color
    root.add(mesh)
    return mesh
  }
  const B = (sx, sy, sz, x, y, z, role = 'primary') => part(boxGeo, sx, sy, sz, x, y, z, role)
  const R = (sx, sy, sz, x, y, z, role = 'primary') => part(roundedGeo, sx, sy, sz, x, y, z, role)
  const C = (radius, height, x, y, z, role = 'metal', tapered = false) =>
    part(tapered ? taperedGeo : cylinderGeo, radius, height, radius, x, y, z, role)
  const rod = (a, b, radius, role = 'metal') => {
    const start = new THREE.Vector3(a[0], a[1], a[2])
    const end = new THREE.Vector3(b[0], b[1], b[2])
    const dir = end.clone().sub(start)
    const mesh = part(cylinderGeo, radius, dir.length(), radius, 0, 0, 0, role)
    mesh.position.copy(start.add(end).multiplyScalar(0.5))
    mesh.quaternion.setFromUnitVectors(new THREE.Vector3(0, 1, 0), dir.normalize())
    return mesh
  }
  const feet4 = (xInset, zInset, footH, y = footH / 2, role = 'wood') => {
    for (const sx of [-1, 1]) for (const sz of [-1, 1]) {
      R(Math.max(1.4, w * 0.035), footH, Math.max(1.4, d * 0.035),
        sx * (w / 2 - xInset), y, sz * (d / 2 - zInset), role)
    }
  }
  const frontPanel = (x, y, width, height, z, role = 'front') => R(width, height, Math.max(0.8, d * 0.018), x, y, z, role)
  const handle = (x, y, z, length = 4, horizontal = false) => {
    if (horizontal) R(length, 1.35, 1.3, x, y, z, 'metal')
    else R(1.35, length, 1.3, x, y, z, 'metal')
    C(1.05, 1.3, x - (horizontal ? length / 2 : 0), y - (horizontal ? 0 : length / 2), z, 'metal')
    C(1.05, 1.3, x + (horizontal ? length / 2 : 0), y + (horizontal ? 0 : length / 2), z, 'metal')
  }
  const apron = (width, depth, y, thickness, role = 'wood') => {
    B(width, thickness, Math.max(2.4, d * 0.045), 0, y, -depth / 2 + d * 0.04, role)
    B(width, thickness, Math.max(2.4, d * 0.045), 0, y, depth / 2 - d * 0.04, role)
    B(Math.max(2.4, w * 0.045), thickness, depth, -width / 2 + w * 0.03, y, 0, role)
    B(Math.max(2.4, w * 0.045), thickness, depth, width / 2 - w * 0.03, y, 0, role)
  }

  switch (catalogId) {
    case 'sofa':
    case 'sofa_loveseat':
    case 'armchair': {
      const base = h * 0.28
      const seats = catalogId === 'armchair' ? 1 : catalogId === 'sofa_loveseat' ? 2 : 3
      const cushionW = w * (seats === 1 ? 0.68 : seats === 2 ? 0.43 : 0.29)
      feet4(w * 0.12, d * 0.11, h * 0.11, h * 0.055, 'wood')
      R(w * 0.96, base, d * 0.83, 0, base / 2 + h * 0.1, d * 0.045, 'wood')
      R(w * 0.97, h * 0.28, d * 0.2, 0, h * 0.54, -d * 0.38, 'upholstery')
      R(w * 0.12, h * 0.48, d * 0.82, -w * 0.44, h * 0.37, d * 0.06, 'upholstery')
      R(w * 0.12, h * 0.48, d * 0.82, w * 0.44, h * 0.37, d * 0.06, 'upholstery')
      for (let i = 0; i < seats; i++) {
        const x = (i - (seats - 1) / 2) * w * (seats === 1 ? 0 : 0.29)
        R(cushionW, h * 0.13, d * 0.59, x, h * 0.37, d * 0.12, 'cushion')
        R(cushionW * 0.96, h * 0.25, d * 0.12, x, h * 0.62, -d * 0.29, 'cushion')
      }
      R(w * 0.18, h * 0.17, d * 0.13, -w * 0.25, h * 0.67, -d * 0.16, 'linen')
      R(w * 0.18, h * 0.17, d * 0.13, w * 0.25, h * 0.67, -d * 0.16, 'accent')
      break
    }
    case 'sectional_sofa': {
      const base = h * 0.27
      feet4(w * 0.1, d * 0.09, h * 0.1, h * 0.05, 'wood')
      R(w * 0.98, base, d * 0.56, 0, base / 2 + h * 0.1, d * 0.2, 'wood')
      R(w * 0.43, base, d * 0.62, -w * 0.275, base / 2 + h * 0.1, -d * 0.08, 'wood')
      R(w * 0.98, h * 0.32, d * 0.16, 0, h * 0.48, -d * 0.39, 'upholstery')
      R(w * 0.16, h * 0.5, d * 0.54, w * 0.42, h * 0.38, d * 0.17, 'upholstery')
      R(w * 0.14, h * 0.5, d * 0.62, -w * 0.43, h * 0.38, -d * 0.08, 'upholstery')
      for (let i = 0; i < 3; i++) {
        const x = (i - 1) * w * 0.29
        R(w * 0.28, h * 0.13, d * 0.38, x, h * 0.37, d * 0.23, 'cushion')
        R(w * 0.27, h * 0.24, d * 0.11, x, h * 0.62, -d * 0.31, 'cushion')
      }
      R(w * 0.34, h * 0.13, d * 0.43, -w * 0.28, h * 0.37, -d * 0.12, 'cushion')
      break
    }
    case 'ottoman': {
      feet4(w * 0.16, d * 0.14, h * 0.16, h * 0.08, 'wood')
      R(w * 0.92, h * 0.62, d * 0.9, 0, h * 0.44, 0, 'upholstery')
      R(w * 0.92, h * 0.18, d * 0.9, 0, h * 0.82, 0, 'cushion')
      for (let i = 0; i < 4; i++) {
        const x = (i - 1.5) * w * 0.18
        B(0.8, h * 0.012, d * 0.72, x, h * 0.87, 0, 'trim')
      }
      break
    }
    case 'coffee_table': {
      feet4(w * 0.1, d * 0.12, h * 0.58, h * 0.29, 'metal')
      R(w * 0.96, h * 0.12, d * 0.96, 0, h * 0.9, 0, 'top')
      B(w * 0.9, h * 0.055, d * 0.82, 0, h * 0.38, 0, 'wood')
      B(w * 0.18, h * 0.05, d * 0.78, -w * 0.32, h * 0.61, 0, 'metal')
      B(w * 0.18, h * 0.05, d * 0.78, w * 0.32, h * 0.61, 0, 'metal')
      break
    }
    case 'round_coffee_table': {
      C(w * 0.48, h * 0.12, 0, h * 0.9, 0, 'top')
      C(w * 0.12, h * 0.58, 0, h * 0.58, 0, 'wood')
      C(w * 0.36, h * 0.07, 0, h * 0.28, 0, 'wood')
      break
    }
    case 'side_table':
    case 'console_table': {
      const console = catalogId === 'console_table'
      const footH = h * (console ? 0.82 : 0.68)
      feet4(w * 0.12, d * 0.14, footH, footH / 2, 'wood')
      R(w * 0.98, h * 0.12, d * 0.98, 0, h * 0.94, 0, 'top')
      if (console) {
        B(w * 0.78, h * 0.045, d * 0.72, 0, h * 0.27, 0, 'wood')
        B(w * 0.08, h * 0.06, d * 0.74, -w * 0.34, h * 0.68, 0, 'wood')
      } else {
        C(w * 0.35, h * 0.045, 0, h * 0.36, 0, 'wood')
      }
      break
    }
    case 'tv_stand': {
      const foot = h * 0.1
      feet4(w * 0.09, d * 0.1, foot, foot / 2, 'metal')
      R(w * 0.98, h * 0.68, d * 0.88, 0, foot + h * 0.35, 0, 'wood')
      R(w * 1.04, h * 0.08, d * 0.96, 0, h * 0.84, 0, 'top')
      for (let i = 0; i < 3; i++) {
        const x = (i - 1) * w * 0.31
        const width = w * 0.29
        frontPanel(x, h * 0.44, width, h * 0.53, d * 0.45, i === 1 ? 'dark' : 'front')
        B(width * 0.75, h * 0.012, 0.8, x, h * 0.7, d * 0.465, 'metal')
        if (i !== 1) handle(x, h * 0.45, d * 0.48, 2.4, true)
      }
      break
    }
    case 'television':
    case 'monitor': {
      const screenW = w * 0.92
      const screenH = h * 0.76
      R(screenW, screenH, Math.max(1.4, d * 0.12), 0, h * 0.61, -d * 0.04, 'dark')
      R(screenW * 0.94, screenH * 0.91, Math.max(0.7, d * 0.035), 0, h * 0.62, d * 0.025, 'screen')
      R(w * 0.045, h * 0.12, d * 0.1, 0, h * 0.15, 0, 'metal')
      R(w * 0.28, h * 0.035, d * 0.42, 0, h * 0.035, 0, 'dark')
      B(w * 0.055, h * 0.008, d * 0.02, 0, h * 0.13, d * 0.04, 'accent')
      break
    }
    case 'wall_tv': {
      // 壁挂电视：薄机身 + 无底座 + 背板挂架，靠 elev 离地挂墙
      const screenW = w * 0.96
      const screenH = h * 0.92
      // 机身（薄）
      R(screenW, screenH, Math.max(1.2, d * 0.3), 0, h * 0.5, 0, 'dark')
      // 屏幕面
      R(screenW * 0.96, screenH * 0.94, Math.max(0.5, d * 0.08), 0, h * 0.5, d * 0.16, 'screen')
      // 背板挂架（墙面贴合侧）
      B(screenW * 0.5, h * 0.3, Math.max(0.6, d * 0.1), 0, h * 0.5, -d * 0.28, 'metal')
      B(screenW * 0.4, h * 0.06, Math.max(0.5, d * 0.12), 0, h * 0.68, -d * 0.3, 'metal')
      // 底部品牌灯
      B(w * 0.04, h * 0.012, Math.max(0.3, d * 0.06), 0, h * 0.03, d * 0.18, 'accent')
      break
    }
    case 'bed':
    case 'single_bed':
    case 'bed_storage': {
      const storage = catalogId === 'bed_storage'
      const foot = h * (storage ? 0.06 : 0.12)
      const frameY = foot + h * (storage ? 0.21 : 0.18)
      const frameH = h * (storage ? 0.34 : 0.22)
      const mattressLift = h * (storage ? 0.28 : 0.22)
      feet4(w * 0.1, d * 0.06, foot, foot / 2, 'wood')
      R(w * 0.98, frameH, d * 0.98, 0, frameY, 0, 'wood')
      R(w * 0.94, h * 0.27, d * 0.92, 0, frameY + mattressLift, 0, 'mattress')
      R(w * 0.9, h * 0.12, d * 0.58, 0, frameY + mattressLift + h * 0.185, d * 0.15, 'linen')
      R(w * 0.96, h * 0.9, d * 0.1, 0, h * 0.54, -d * 0.46, 'upholstery')
      for (let i = 0; i < 2; i++) {
        const x = (i ? 1 : -1) * w * 0.23
        R(w * 0.4, h * 0.11, d * 0.17, x, frameY + mattressLift + h * 0.17, -d * 0.34, 'cushion')
      }
      R(w * 0.94, h * 0.09, d * 0.18, 0, frameY + mattressLift + h * 0.25, d * 0.31, 'accent')
      if (storage) {
        for (let i = 0; i < 3; i++) {
          const x = (i - 1) * w * 0.3
          frontPanel(x, frameY, w * 0.27, h * 0.22, d * 0.5, 'front')
          handle(x, frameY, d * 0.525, w * 0.1, true)
        }
      }
      for (let i = 0; i < 4; i++) B(w * 0.018, h * 0.025, 0.7, (i - 1.5) * w * 0.2, h * 0.56, -d * 0.405, 'metal')
      break
    }
    case 'wardrobe': {
      const foot = h * 0.035
      feet4(w * 0.08, d * 0.1, foot, foot / 2, 'wood')
      R(w * 0.96, h * 0.91, d * 0.94, 0, foot + h * 0.47, 0, 'wood')
      B(w * 0.98, h * 0.035, d * 0.98, 0, h * 0.96, 0, 'top')
      for (let i = 0; i < 2; i++) {
        const x = (i ? 1 : -1) * w * 0.245
        frontPanel(x, h * 0.5, w * 0.47, h * 0.82, d * 0.485, i ? 'front' : 'primary')
        B(w * 0.34, h * 0.009, 0.65, x, h * 0.81, d * 0.495, 'trim')
        B(w * 0.34, h * 0.009, 0.65, x, h * 0.19, d * 0.495, 'trim')
        R(1.5, h * 0.27, 1.6, x + (i ? -w * 0.15 : w * 0.15), h * 0.5, d * 0.51, 'metal')
      }
      B(w * 0.98, h * 0.045, d * 0.98, 0, foot + h * 0.04, 0, 'wood')
      break
    }
    case 'nightstand': {
      const foot = h * 0.12
      feet4(w * 0.12, d * 0.1, foot, foot / 2, 'wood')
      R(w * 0.96, h * 0.7, d * 0.9, 0, foot + h * 0.36, 0, 'wood')
      R(w * 1.04, h * 0.09, d * 0.98, 0, h * 0.87, 0, 'top')
      for (let i = 0; i < 2; i++) {
        const y = foot + h * (0.58 - i * 0.29)
        frontPanel(0, y, w * 0.86, h * 0.27, d * 0.46, 'front')
        C(w * 0.035, 1.5, 0, y, d * 0.485, 'metal')
      }
      break
    }
    case 'dresser': {
      const foot = h * 0.075
      feet4(w * 0.11, d * 0.12, foot, foot / 2, 'wood')
      R(w * 0.96, h * 0.78, d * 0.9, 0, foot + h * 0.39, 0, 'wood')
      R(w * 1.03, h * 0.08, d * 0.98, 0, h * 0.93, 0, 'top')
      for (let row = 0; row < 4; row++) {
        const y = foot + h * (0.12 + row * 0.19)
        frontPanel(0, y, w * 0.84, h * 0.17, d * 0.46, 'front')
        for (const sx of [-1, 1]) C(1.1, 1.3, sx * w * 0.22, y, d * 0.49, 'metal')
      }
      break
    }
    case 'crib': {
      const baseY = h * 0.22
      R(w * 0.92, h * 0.1, d * 0.92, 0, baseY, 0, 'wood')
      R(w * 0.82, h * 0.1, d * 0.82, 0, baseY + h * 0.07, 0, 'mattress')
      for (const sx of [-1, 1]) {
        R(w * 0.075, h * 0.56, d * 0.94, sx * w * 0.46, h * 0.61, 0, 'wood')
        for (let i = 0; i < 7; i++) {
          const z = (i - 3) * d * 0.12
          rod([sx * w * 0.46, baseY + h * 0.12, z], [sx * w * 0.46, h * 0.92, z], 1.15, 'trim')
        }
      }
      for (const sz of [-1, 1]) {
        R(w * 0.94, h * 0.56, d * 0.075, 0, h * 0.61, sz * d * 0.46, 'wood')
        for (let i = 0; i < 5; i++) {
          const x = (i - 2) * w * 0.17
          rod([x, baseY + h * 0.12, sz * d * 0.46], [x, h * 0.9, sz * d * 0.46], 1.15, 'trim')
        }
      }
      break
    }
    case 'vanity': {
      const topY = h * 0.77
      R(w * 0.98, h * 0.09, d * 0.95, 0, topY, 0, 'top')
      feet4(w * 0.12, d * 0.11, h * 0.62, h * 0.31, 'wood')
      R(w * 0.46, h * 0.38, d * 0.72, 0, h * 0.49, -d * 0.03, 'wood')
      for (let i = 0; i < 2; i++) {
        const x = (i ? 1 : -1) * w * 0.12
        frontPanel(x, h * (0.48 + i * 0.17), w * 0.18, h * 0.14, d * 0.36, 'front')
        C(1.1, 1.2, x, h * (0.48 + i * 0.17), d * 0.39, 'metal')
      }
      R(w * 0.55, h * 0.35, d * 0.045, 0, h * 0.96, -d * 0.4, 'wood')
      R(w * 0.48, h * 0.29, d * 0.012, 0, h * 0.96, -d * 0.37, 'glass')
      break
    }
    case 'dining_table':
    case 'dining_table_extendable': {
      const top = h * 0.12
      feet4(w * 0.12, d * 0.12, h * 0.77, h * 0.385, 'wood')
      apron(w * 0.86, d * 0.86, h * 0.79, h * 0.1, 'wood')
      R(w * 0.98, top, d * 0.98, 0, h - top / 2, 0, 'top')
      if (catalogId === 'dining_table_extendable') {
        for (const sx of [-1, 1]) B(0.8, h * 0.008, d * 0.9, sx * w * 0.1, h - top * 0.05, 0, 'accent')
        B(w * 0.18, h * 0.025, d * 0.82, 0, h * 0.79, 0, 'trim')
      } else {
        for (let i = 0; i < 2; i++) {
          const x = (i ? 1 : -1) * w * 0.27
          B(w * 0.012, h * 0.008, d * 0.78, x, h - top * 0.15, 0, 'accent')
        }
      }
      break
    }
    case 'chair':
    case 'upholstered_chair': {
      const seatY = h * 0.46
      for (const sx of [-1, 1]) for (const sz of [-1, 1]) {
        rod([sx * w * 0.36, 0, sz * d * 0.34], [sx * w * 0.3, seatY, sz * d * 0.3], Math.max(1.2, w * 0.045), 'wood')
      }
      R(w * 0.94, h * 0.08, d * 0.92, 0, seatY, d * 0.02, 'wood')
      R(w * 0.84, h * 0.09, d * 0.8, 0, seatY + h * 0.07, d * 0.02, 'upholstery')
      for (const sx of [-1, 1]) {
        rod([sx * w * 0.34, seatY, -d * 0.32], [sx * w * 0.34, h * 0.94, -d * 0.39], Math.max(1.3, w * 0.04), 'wood')
      }
      R(w * 0.83, h * 0.42, d * 0.09, 0, h * 0.72, -d * 0.39, 'wood')
      R(w * 0.69, h * 0.29, d * 0.035, 0, h * 0.72, -d * 0.44, 'cushion')
      for (let i = 0; i < 4; i++) {
        const x = (i - 1.5) * w * 0.16
        rod([x, seatY + h * 0.12, -d * 0.39], [x, h * 0.91, -d * 0.39], Math.max(0.65, w * 0.018), 'wood')
      }
      break
    }
    case 'bar_stool': {
      const seatY = h * 0.78
      C(w * 0.44, h * 0.11, 0, seatY, 0, 'upholstery')
      R(w * 0.42, h * 0.045, d * 0.42, 0, seatY + h * 0.075, 0, 'cushion')
      for (const sx of [-1, 1]) for (const sz of [-1, 1]) {
        rod([sx * w * 0.34, 0, sz * d * 0.34], [sx * w * 0.29, seatY, sz * d * 0.29], 1.8, 'metal')
      }
      const footRing = part(torusGeo, w * 0.34, d * 0.34, 10, 0, h * 0.34, 0, 'metal')
      footRing.rotation.x = Math.PI / 2
      for (const sx of [-1, 1]) B(w * 0.62, h * 0.025, 1.8, 0, h * 0.34, sx * d * 0.29, 'metal')
      break
    }
    case 'bench': {
      const seatY = h * 0.82
      for (let i = 0; i < 3; i++) B(w * 0.96, h * 0.07, d * 0.28, 0, seatY, (i - 1) * d * 0.3, 'top')
      for (const sx of [-1, 1]) {
        R(w * 0.1, h * 0.68, d * 0.82, sx * w * 0.37, h * 0.39, 0, 'wood')
        B(w * 0.1, h * 0.06, d * 0.78, sx * w * 0.37, h * 0.13, 0, 'metal')
      }
      break
    }
    case 'counter': {
      const toe = h * 0.07
      B(w * 0.94, toe, d * 0.88, 0, toe / 2, 0, 'dark')
      R(w * 0.96, h * 0.72, d * 0.88, 0, toe + h * 0.36, 0, 'wood')
      R(w * 1.05, h * 0.09, d * 0.98, 0, h * 0.84, 0, 'top')
      for (let i = 0; i < 3; i++) {
        const x = (i - 1) * w * 0.31
        frontPanel(x, toe + h * 0.39, w * 0.29, h * 0.66, d * 0.45, 'front')
        handle(x, toe + h * 0.69, d * 0.49, w * 0.12, true)
      }
      R(w * 0.38, h * 0.014, d * 0.29, -w * 0.18, h * 0.895, -d * 0.12, 'dark')
      R(w * 0.32, h * 0.012, d * 0.23, -w * 0.18, h * 0.91, -d * 0.12, 'glass')
      rod([-w * 0.18, h * 0.9, -d * 0.35], [-w * 0.18, h * 1.08, -d * 0.35], 1.4, 'metal')
      rod([-w * 0.18, h * 1.08, -d * 0.35], [-w * 0.18, h * 1.08, -d * 0.22], 1.4, 'metal')
      break
    }
    case 'upper_cabinet': {
      R(w * 0.98, h * 0.92, d * 0.92, 0, h * 0.52, 0, 'wood')
      R(w * 1.03, h * 0.055, d * 0.97, 0, h * 0.985, 0, 'top')
      for (let i = 0; i < 2; i++) {
        const x = (i ? 1 : -1) * w * 0.245
        frontPanel(x, h * 0.52, w * 0.47, h * 0.82, d * 0.48, 'front')
        R(1.3, h * 0.26, 1.5, x + (i ? -w * 0.15 : w * 0.15), h * 0.52, d * 0.51, 'metal')
      }
      B(w * 0.85, h * 0.025, d * 0.82, 0, h * 0.27, 0, 'top')
      break
    }
    case 'oven': {
      R(w * 0.96, h * 0.96, d * 0.94, 0, h * 0.49, 0, 'dark')
      R(w * 0.91, h * 0.67, d * 0.055, 0, h * 0.4, d * 0.48, 'front')
      R(w * 0.72, h * 0.43, d * 0.025, 0, h * 0.39, d * 0.52, 'glass')
      R(w * 0.86, h * 0.12, d * 0.05, 0, h * 0.87, d * 0.48, 'metal')
      for (let i = 0; i < 3; i++) C(w * 0.035, 1.4, (i - 1) * w * 0.16, h * 0.87, d * 0.52, 'metal')
      B(w * 0.65, h * 0.012, 1, 0, h * 0.13, d * 0.48, 'accent')
      break
    }
    case 'microwave': {
      R(w * 0.98, h * 0.94, d * 0.94, 0, h * 0.49, 0, 'ceramic')
      R(w * 0.72, h * 0.72, d * 0.04, -w * 0.1, h * 0.5, d * 0.49, 'dark')
      R(w * 0.65, h * 0.64, d * 0.018, -w * 0.1, h * 0.5, d * 0.52, 'glass')
      B(w * 0.02, h * 0.58, 0.8, w * 0.31, h * 0.5, d * 0.52, 'metal')
      R(w * 0.08, h * 0.08, d * 0.02, w * 0.34, h * 0.77, d * 0.53, 'screen')
      for (let i = 0; i < 3; i++) C(1.2, 1.2, w * 0.34, h * (0.55 - i * 0.13), d * 0.53, 'metal')
      break
    }
    case 'cooktop': {
      R(w * 0.98, h * 0.2, d * 0.96, 0, h * 0.83, 0, 'glass')
      for (const sx of [-1, 1]) for (const sz of [-1, 1]) {
        const x = sx * w * 0.24, z = sz * d * 0.23
        C(w * 0.17, h * 0.045, x, h * 0.95, z, 'metal')
        C(w * 0.11, h * 0.035, x, h * 0.98, z, 'dark')
        C(w * 0.035, h * 0.04, x, h * 0.995, z, 'accent')
      }
      break
    }
    case 'kitchen_sink': {
      R(w * 0.98, h * 0.09, d * 0.96, 0, h * 0.9, 0, 'metal')
      R(w * 0.62, h * 0.025, d * 0.62, 0, h * 0.83, 0, 'dark')
      R(w * 0.55, h * 0.018, d * 0.55, 0, h * 0.81, 0, 'ceramic')
      rod([0, h * 0.88, -d * 0.37], [0, h * 1.28, -d * 0.37], 1.3, 'metal')
      rod([0, h * 1.28, -d * 0.37], [0, h * 1.28, -d * 0.12], 1.3, 'metal')
      rod([0, h * 1.28, -d * 0.12], [0, h * 0.98, -d * 0.12], 1.3, 'metal')
      break
    }
    case 'dishwasher': {
      R(w * 0.96, h * 0.95, d * 0.95, 0, h * 0.48, 0, 'ceramic')
      frontPanel(0, h * 0.47, w * 0.9, h * 0.72, d * 0.49, 'front')
      R(w * 0.7, h * 0.055, d * 0.025, 0, h * 0.87, d * 0.53, 'metal')
      B(w * 0.84, h * 0.012, 1, 0, h * 0.84, d * 0.535, 'dark')
      break
    }
    case 'range_hood': {
      R(w * 0.16, h * 0.56, d * 0.2, 0, h * 0.72, -d * 0.3, 'metal')
      R(w * 0.96, h * 0.22, d * 0.76, 0, h * 0.31, 0, 'metal')
      B(w * 0.78, h * 0.025, d * 0.52, 0, h * 0.18, 0, 'dark')
      for (let i = 0; i < 6; i++) B(w * 0.012, h * 0.018, d * 0.48, (i - 2.5) * w * 0.1, h * 0.18, 0, 'trim')
      break
    }
    case 'fridge': {
      const foot = h * 0.035
      R(w * 0.96, h * 0.94, d * 0.96, 0, foot + h * 0.47, 0, 'ceramic')
      R(w * 0.99, h * 0.58, d * 0.045, 0, foot + h * 0.67, d * 0.49, 'front')
      R(w * 0.99, h * 0.32, d * 0.045, 0, foot + h * 0.17, d * 0.49, 'front')
      B(w * 0.91, h * 0.012, 1, 0, foot + h * 0.35, d * 0.516, 'dark')
      R(w * 0.035, h * 0.37, d * 0.025, w * 0.35, foot + h * 0.68, d * 0.53, 'metal')
      R(w * 0.035, h * 0.21, d * 0.025, w * 0.35, foot + h * 0.17, d * 0.53, 'metal')
      R(w * 0.15, h * 0.06, d * 0.02, -w * 0.28, foot + h * 0.79, d * 0.52, 'screen')
      for (let i = 0; i < 4; i++) B(w * 0.58, h * 0.008, 0.7, 0, foot + h * (0.045 + i * 0.018), d * 0.47, 'dark')
      break
    }
    case 'desk': {
      const topY = h * 0.84
      R(w * 0.98, h * 0.1, d * 0.98, 0, topY, 0, 'top')
      const pedestalX = -w * 0.32
      R(w * 0.29, h * 0.6, d * 0.78, pedestalX, h * 0.39, -d * 0.02, 'wood')
      for (let i = 0; i < 3; i++) {
        const y = h * (0.67 - i * 0.19)
        frontPanel(pedestalX, y, w * 0.25, h * 0.16, d * 0.39, 'front')
        C(1.2, 1.3, pedestalX, y, d * 0.415, 'metal')
      }
      for (const sx of [-1, 1]) {
        const x = sx * w * 0.39
        if (sx < 0) continue
        for (const sz of [-1, 1]) B(w * 0.055, topY - h * 0.1, d * 0.06, x, (topY - h * 0.1) / 2, sz * d * 0.4, 'metal')
        B(w * 0.62, h * 0.055, d * 0.055, w * 0.08, h * 0.31, 0, 'wood')
      }
      R(w * 0.28, h * 0.2, d * 0.018, w * 0.13, topY + h * 0.17, -d * 0.18, 'dark')
      R(w * 0.25, h * 0.17, d * 0.012, w * 0.13, topY + h * 0.17, -d * 0.168, 'screen')
      rod([w * 0.13, topY + h * 0.07, -d * 0.18], [w * 0.13, topY + h * 0.1, -d * 0.18], Math.max(0.8, w * 0.02), 'metal')
      R(w * 0.15, h * 0.018, d * 0.1, 0, topY + h * 0.065, -d * 0.28, 'accent')
      break
    }
    case 'bookshelf': {
      const side = w * 0.055
      B(side, h, d, -w / 2 + side / 2, h / 2, 0, 'wood')
      B(side, h, d, w / 2 - side / 2, h / 2, 0, 'wood')
      B(w, h * 0.045, d, 0, h * 0.975, 0, 'top')
      B(w, h * 0.045, d, 0, h * 0.025, 0, 'wood')
      B(w * 0.88, h * 0.94, d * 0.035, 0, h * 0.5, -d * 0.47, 'back')
      for (let shelf = 1; shelf <= 4; shelf++) {
        const y = h * shelf / 5
        B(w * 0.91, h * 0.035, d * 0.9, 0, y, 0, 'top')
        if (shelf === 4) continue
        const count = shelf % 2 ? 5 : 4
        for (let i = 0; i < count; i++) {
          const bw = w * (0.075 + (i % 2) * 0.012)
          const bh = h * (0.15 + ((i * 7 + shelf * 3) % 5) * 0.018)
          const x = -w * 0.39 + i * w * 0.17
          const z = d * 0.24
          const color = ['#7b4b3a', '#526b62', '#35465b', '#c49a62', '#a86850', '#637b8a'][(i + shelf) % 6]
          const bookY = y + h * 0.02 + bh / 2
          const book = R(bw, bh, d * 0.25, x, bookY, z, 'book', color)
          book.rotation.z = (i % 3 === 0 ? -1 : 1) * 0.025
          B(bw * 0.72, bh * 0.06, d * 0.012, x, bookY - bh * 0.25, z + d * 0.13, 'bookMark')
        }
      }
      break
    }
    case 'bathtub': {
      const foot = h * 0.055
      const wallThicknessX = w * 0.105
      const wallThicknessZ = d * 0.09
      const wallHeight = h * 0.34
      const wallBottom = foot + h * 0.14
      const wallY = wallBottom + wallHeight / 2
      const rimY = wallBottom + wallHeight + h * 0.025

      // 低矮底座和内胆底板分开建模；四片围边留下真实可见的凹腔。
      feet4(w * 0.1, d * 0.1, foot, foot / 2, 'metal')
      R(w * 0.9, h * 0.15, d * 0.9, 0, foot + h * 0.075, 0, 'ceramic')
      R(w * 0.68, h * 0.035, d * 0.68, 0, wallBottom + h * 0.035, 0, 'ceramic')
      R(wallThicknessX, wallHeight, d * 0.86, -w * 0.415, wallY, 0, 'ceramic')
      R(wallThicknessX, wallHeight, d * 0.86, w * 0.415, wallY, 0, 'ceramic')
      R(w * 0.86, wallHeight, wallThicknessZ, 0, wallY, -d * 0.415, 'ceramic')
      R(w * 0.86, wallHeight, wallThicknessZ, 0, wallY, d * 0.415, 'ceramic')
      R(w * 0.96, h * 0.055, d * 0.1, 0, rimY, -d * 0.43, 'ceramic')
      R(w * 0.96, h * 0.055, d * 0.1, 0, rimY, d * 0.43, 'ceramic')
      R(w * 0.1, h * 0.055, d * 0.78, -w * 0.43, rimY, 0, 'ceramic')
      R(w * 0.1, h * 0.055, d * 0.78, w * 0.43, rimY, 0, 'ceramic')
      R(w * 0.62, h * 0.018, d * 0.62, 0, wallBottom + h * 0.055, 0, 'water')

      // 靠墙一端布置双控把手和弧形出水嘴。
      for (const sx of [-1, 1]) {
        C(1.6, h * 0.07, sx * w * 0.18, rimY + h * 0.04, -d * 0.37, 'metal')
        R(w * 0.055, h * 0.012, d * 0.06, sx * w * 0.18, rimY + h * 0.08, -d * 0.37, 'metal')
      }
      rod([0, rimY, -d * 0.39], [0, rimY + h * 0.17, -d * 0.39], 1.4, 'metal')
      rod([0, rimY + h * 0.17, -d * 0.39], [0, rimY + h * 0.2, -d * 0.31], 1.4, 'metal')
      rod([0, rimY + h * 0.2, -d * 0.31], [0, rimY + h * 0.12, -d * 0.23], 1.4, 'metal')
      C(1.8, 0.7, 0, wallBottom + h * 0.07, d * 0.25, 'metal')
      break
    }
    case 'toilet': {
      const baseH = h * 0.27
      part(taperedGeo, w * 0.34, baseH, d * 0.28, 0, baseH / 2, d * 0.13, 'ceramic')
      R(w * 0.78, h * 0.12, d * 0.3, 0, baseH + h * 0.06, d * 0.13, 'ceramic')
      const seat = part(torusGeo, w * 0.34, d * 0.27, 16, 0, baseH + h * 0.14, d * 0.15, 'ceramic')
      seat.rotation.x = Math.PI / 2
      R(w * 0.76, h * 0.055, d * 0.29, 0, baseH + h * 0.21, d * 0.15, 'ceramic')
      R(w * 0.78, h * 0.55, d * 0.28, 0, h * 0.7, -d * 0.34, 'ceramic')
      R(w * 0.08, h * 0.06, d * 0.08, 0, h * 0.99, -d * 0.34, 'metal')
      break
    }
    case 'washer': {
      const foot = h * 0.035
      feet4(w * 0.12, d * 0.1, foot, foot / 2, 'rubber')
      R(w * 0.96, h * 0.9, d * 0.95, 0, foot + h * 0.45, 0, 'ceramic')
      R(w * 0.93, h * 0.14, d * 0.035, 0, foot + h * 0.84, d * 0.49, 'front')
      R(w * 0.08, h * 0.08, d * 0.025, -w * 0.34, foot + h * 0.84, d * 0.52, 'screen')
      C(w * 0.055, 1.5, w * 0.31, foot + h * 0.84, d * 0.52, 'metal')
      for (let i = 0; i < 3; i++) C(w * 0.018, 1.1, w * (0.08 + i * 0.065), foot + h * 0.84, d * 0.52, 'accent')
      const doorZ = d * 0.51
      part(torusGeo, w * 0.34, h * 0.27, 20, 0, foot + h * 0.45, doorZ, 'metal')
      const glass = part(cylinderGeo, w * 0.24, d * 0.025, h * 0.2, 0, foot + h * 0.45, d * 0.49, 'glass')
      glass.rotation.x = Math.PI / 2
      part(torusGeo, w * 0.24, h * 0.2, 16, 0, foot + h * 0.45, d * 0.515, 'dark')
      B(w * 0.22, h * 0.02, d * 0.018, 0, foot + h * 0.2, d * 0.51, 'metal')
      break
    }
    case 'bathroom_vanity': {
      const foot = h * 0.07
      R(w * 0.94, h * 0.68, d * 0.86, 0, foot + h * 0.34, 0, 'wood')
      R(w * 1.04, h * 0.09, d * 0.96, 0, h * 0.82, 0, 'ceramic')
      for (let i = 0; i < 2; i++) {
        const x = (i ? 1 : -1) * w * 0.23
        frontPanel(x, foot + h * 0.36, w * 0.42, h * 0.58, d * 0.45, 'front')
        C(1.3, 1.4, x, foot + h * 0.39, d * 0.49, 'metal')
      }
      R(w * 0.42, h * 0.03, d * 0.39, 0, h * 0.84, 0, 'dark')
      R(w * 0.34, h * 0.024, d * 0.31, 0, h * 0.83, 0, 'water')
      rod([0, h * 0.84, -d * 0.34], [0, h * 1.05, -d * 0.34], 1.3, 'metal')
      rod([0, h * 1.05, -d * 0.34], [0, h * 1.05, -d * 0.2], 1.3, 'metal')
      break
    }
    case 'shower': {
      R(w * 0.98, h * 0.045, d * 0.98, 0, h * 0.025, 0, 'ceramic')
      R(w * 0.84, h * 0.025, d * 0.84, 0, h * 0.05, 0, 'water')
      for (const sx of [-1, 1]) {
        B(w * 0.018, h * 0.94, d * 0.018, sx * w * 0.47, h * 0.5, -d * 0.45, 'metal')
      }
      B(w * 0.94, h * 0.94, d * 0.016, 0, h * 0.5, -d * 0.45, 'glass')
      B(w * 0.016, h * 0.94, d * 0.94, w * 0.47, h * 0.5, 0, 'glass')
      for (const sx of [-1, 1]) for (const sz of [-1, 1]) {
        C(1.2, h * 0.94, sx * w * 0.47, h * 0.5, sz * d * 0.45, 'metal')
      }
      rod([-w * 0.38, h * 0.62, -d * 0.38], [-w * 0.38, h * 0.88, -d * 0.38], 1.4, 'metal')
      rod([-w * 0.38, h * 0.88, -d * 0.38], [-w * 0.2, h * 0.88, -d * 0.38], 1.4, 'metal')
      C(w * 0.12, 1.8, -w * 0.2, h * 0.88, -d * 0.38, 'metal')
      R(w * 0.04, h * 0.11, d * 0.04, -w * 0.4, h * 0.38, -d * 0.38, 'metal')
      break
    }
    case 'mirror': {
      R(w * 0.98, h * 0.98, d * 0.16, 0, h * 0.5, 0, 'wood')
      R(w * 0.82, h * 0.88, d * 0.04, 0, h * 0.53, d * 0.09, 'glass')
      R(w * 0.7, h * 0.035, d * 0.18, 0, h * 0.035, 0, 'metal')
      rod([-w * 0.32, h * 0.06, 0], [-w * 0.42, 0, -d * 0.4], 1.6, 'metal')
      rod([w * 0.32, h * 0.06, 0], [w * 0.42, 0, -d * 0.4], 1.6, 'metal')
      break
    }
    case 'towel_rack': {
      for (const sx of [-1, 1]) {
        B(w * 0.05, h * 0.86, d * 0.1, sx * w * 0.42, h * 0.5, -d * 0.35, 'metal')
        C(2, h * 0.035, sx * w * 0.42, h * 0.88, -d * 0.35, 'metal')
      }
      for (let i = 0; i < 3; i++) {
        const y = h * (0.22 + i * 0.29)
        rod([-w * 0.42, y, 0], [w * 0.42, y, 0], 1.5, 'metal')
      }
      R(w * 0.7, h * 0.12, d * 0.24, 0, h * 0.52, d * 0.03, 'linen')
      break
    }
    case 'office_chair': {
      const seatY = h * 0.46
      C(w * 0.11, h * 0.28, 0, h * 0.14, 0, 'metal')
      for (let i = 0; i < 5; i++) {
        const angle = i * Math.PI * 2 / 5
        const x = Math.cos(angle) * w * 0.39
        const z = Math.sin(angle) * d * 0.39
        rod([0, h * 0.08, 0], [x, h * 0.08, z], 1.8, 'metal')
        C(w * 0.055, h * 0.07, x, h * 0.045, z, 'rubber')
      }
      R(w * 0.78, h * 0.1, d * 0.72, 0, seatY, d * 0.04, 'upholstery')
      R(w * 0.72, h * 0.36, d * 0.12, 0, h * 0.72, -d * 0.29, 'upholstery')
      for (const sx of [-1, 1]) {
        B(w * 0.055, h * 0.04, d * 0.42, sx * w * 0.39, h * 0.57, -d * 0.04, 'metal')
        R(w * 0.07, h * 0.2, d * 0.07, sx * w * 0.39, h * 0.47, -d * 0.04, 'metal')
      }
      break
    }
    case 'file_cabinet': {
      const foot = h * 0.045
      R(w * 0.96, h * 0.91, d * 0.93, 0, foot + h * 0.455, 0, 'metal')
      for (let i = 0; i < 4; i++) {
        const y = foot + h * (0.12 + i * 0.2)
        frontPanel(0, y, w * 0.88, h * 0.18, d * 0.485, 'front')
        R(w * 0.16, h * 0.025, 1.4, 0, y + h * 0.035, d * 0.51, 'metal')
        B(w * 0.05, h * 0.035, 1.1, w * 0.3, y, d * 0.51, 'accent')
      }
      R(w * 0.98, h * 0.035, d * 0.97, 0, h * 0.975, 0, 'top')
      break
    }
    case 'plant': {
      const pot = C(w * 0.32, h * 0.24, 0, h * 0.12, 0, 'ceramic', true)
      pot.rotation.z = Math.PI
      C(w * 0.29, h * 0.025, 0, h * 0.245, 0, 'soil')
      rod([0, h * 0.24, 0], [0, h * 0.78, 0], 1.3, 'leaf')
      const leaves = [
        [-0.22, 0.48, -0.05], [0.2, 0.55, 0.02], [-0.18, 0.69, 0.08],
        [0.18, 0.76, -0.04], [-0.08, 0.88, -0.03], [0.09, 0.62, -0.14],
      ]
      leaves.forEach(([sx, sy, sz], i) => {
        const x = sx * w, y = sy * h, z = sz * d
        rod([0, h * (sy - 0.08), 0], [x * 0.72, y, z * 0.72], 0.9, 'leaf')
        const leaf = part(sphereGeo, w * (i % 2 ? 0.13 : 0.11), h * 0.075, d * 0.08, x, y, z, 'leaf')
        leaf.rotation.z = sx * 0.55
      })
      break
    }
    case 'floor_lamp':
    case 'table_lamp': {
      const floorLamp = catalogId === 'floor_lamp'
      C(w * 0.34, h * 0.06, 0, h * 0.03, 0, 'metal')
      C(w * 0.055, h * (floorLamp ? 0.78 : 0.48), 0, h * (floorLamp ? 0.45 : 0.29), 0, 'metal')
      const shadeY = floorLamp ? h * 0.87 : h * 0.76
      part(taperedGeo, w * 0.34, h * 0.2, d * 0.34, 0, shadeY, 0, 'shade')
      C(w * 0.08, h * 0.025, 0, shadeY - h * 0.12, 0, 'accent')
      C(w * 0.22, h * 0.018, 0, shadeY - h * 0.17, 0, 'emitter')
      break
    }
    case 'rug': {
      R(w, h * 0.24, d, 0, h * 0.38, 0, 'rug')
      R(w * 0.94, h * 0.08, d * 0.94, 0, h * 0.53, 0, 'accent')
      R(w * 0.88, h * 0.08, d * 0.88, 0, h * 0.6, 0, 'rug')
      for (let i = 0; i < 9; i++) {
        const x = (i - 4) * w * 0.105
        B(w * 0.006, h * 0.2, d * 0.018, x, h * 0.38, d * 0.5, 'trim')
        B(w * 0.006, h * 0.2, d * 0.018, x, h * 0.38, -d * 0.5, 'trim')
      }
      break
    }
    case 'shoe_cabinet': {
      const foot = h * 0.07
      feet4(w * 0.1, d * 0.12, foot, foot / 2, 'metal')
      R(w * 0.97, h * 0.66, d * 0.93, 0, foot + h * 0.33, 0, 'wood')
      R(w * 1.02, h * 0.05, d * 0.97, 0, h * 0.86, 0, 'top')
      for (let i = 0; i < 3; i++) {
        const y = foot + h * (0.13 + i * 0.21)
        frontPanel(0, y, w * 0.88, h * 0.19, d * 0.47, 'front')
        handle(0, y, d * 0.5, 2.6, true)
      }
      C(w * 0.06, h * 0.09, -w * 0.28, h * 0.93, 0, 'ceramic')
      C(w * 0.045, h * 0.06, w * 0.26, h * 0.92, 0, 'accent')
      break
    }
    case 'recliner': {
      const seatY = h * 0.42
      feet4(w * 0.16, d * 0.1, h * 0.1, h * 0.05, 'metal')
      R(w * 0.92, h * 0.14, d * 0.86, 0, seatY, d * 0.02, 'upholstery')
      R(w * 0.86, h * 0.13, d * 0.8, 0, seatY + h * 0.11, d * 0.05, 'cushion')
      R(w * 0.92, h * 0.5, d * 0.18, 0, h * 0.66, -d * 0.4, 'upholstery')
      R(w * 0.5, h * 0.16, d * 0.12, 0, h * 0.74, -d * 0.32, 'accent')
      for (const sx of [-1, 1]) R(w * 0.14, h * 0.24, d * 0.86, sx * w * 0.43, h * 0.54, d * 0.02, 'upholstery')
      R(w * 0.82, h * 0.1, d * 0.32, 0, h * 0.28, d * 0.52, 'upholstery')
      B(w * 0.7, h * 0.03, d * 0.2, 0, h * 0.21, d * 0.5, 'metal')
      break
    }
    case 'display_cabinet': {
      const foot = h * 0.03
      R(w * 0.96, h * 0.92, d * 0.9, 0, foot + h * 0.46, 0, 'wood')
      B(w * 0.99, h * 0.025, d * 0.95, 0, h * 0.975, 0, 'top')
      for (let i = 0; i < 4; i++) B(w * 0.84, h * 0.012, d * 0.78, 0, foot + h * (0.18 + i * 0.2), 0, 'accent')
      for (const sx of [-1, 1]) R(w * 0.02, h * 0.88, d * 0.86, sx * w * 0.44, foot + h * 0.46, 0, 'trim')
      for (const sx of [-1, 1]) {
        R(w * 0.42, h * 0.86, Math.max(0.7, d * 0.04), sx * w * 0.22, foot + h * 0.47, d * 0.45, 'glass')
        C(1.1, h * 0.12, sx * w * 0.05, foot + h * 0.5, d * 0.49, 'metal')
      }
      C(w * 0.06, h * 0.06, -w * 0.2, h * 0.33, 0, 'ceramic')
      C(w * 0.045, h * 0.05, w * 0.18, h * 0.73, 0, 'accent')
      break
    }
    case 'daybed': {
      R(w * 0.98, h * 0.3, d * 0.96, 0, h * 0.17, 0, 'wood')
      R(w * 0.94, h * 0.26, d * 0.9, 0, h * 0.52, d * 0.02, 'mattress')
      R(w * 0.9, h * 0.12, d * 0.62, 0, h * 0.7, d * 0.14, 'linen')
      R(w * 0.32, h * 0.22, d * 0.5, 0, h * 0.7, -d * 0.22, 'cushion')
      R(w * 0.22, h * 0.16, d * 0.22, -w * 0.28, h * 0.72, -d * 0.16, 'accent')
      for (let i = 0; i < 3; i++) frontPanel((i - 1) * w * 0.3, h * 0.16, w * 0.27, h * 0.14, d * 0.47, 'front')
      break
    }
    case 'bench_end': {
      for (const sx of [-1, 1]) for (const sz of [-1, 1]) {
        rod([sx * w * 0.42, 0, sz * d * 0.34], [sx * w * 0.4, h * 0.74, sz * d * 0.32], Math.max(1.2, w * 0.03), 'wood')
      }
      R(w * 0.94, h * 0.1, d * 0.86, 0, h * 0.78, 0, 'wood')
      R(w * 0.9, h * 0.16, d * 0.82, 0, h * 0.9, 0, 'cushion')
      for (const sx of [-1, 1]) B(w * 0.018, h * 0.04, d * 0.7, sx * w * 0.46, h * 0.93, 0, 'trim')
      break
    }
    case 'sideboard': {
      const foot = h * 0.14
      feet4(w * 0.08, d * 0.12, foot, foot / 2, 'metal')
      R(w * 0.97, h * 0.6, d * 0.9, 0, foot + h * 0.3, 0, 'wood')
      R(w * 1.02, h * 0.06, d * 0.96, 0, h * 0.78, 0, 'top')
      for (let i = 0; i < 3; i++) {
        const x = (i - 1) * w * 0.31
        frontPanel(x, foot + h * 0.31, w * 0.29, h * 0.53, d * 0.46, i === 1 ? 'dark' : 'front')
        if (i !== 1) handle(x, foot + h * 0.31, d * 0.49, 2.6, true)
      }
      C(w * 0.055, h * 0.12, -w * 0.3, h * 0.87, 0, 'ceramic', true)
      B(w * 0.16, h * 0.02, d * 0.3, w * 0.24, h * 0.82, 0, 'accent')
      break
    }
    case 'round_dining_table': {
      C(w * 0.48, h * 0.09, 0, h * 0.95, 0, 'top')
      C(w * 0.09, h * 0.72, 0, h * 0.49, 0, 'wood', true)
      C(w * 0.3, h * 0.035, 0, h * 0.16, 0, 'metal')
      C(w * 0.26, h * 0.03, 0, h * 0.1, 0, 'metal')
      C(w * 0.12, h * 0.05, 0, h * 0.03, 0, 'metal')
      break
    }
    case 'kitchen_island': {
      R(w * 0.9, h * 0.8, d * 0.84, 0, h * 0.4, 0, 'wood')
      R(w * 1.04, h * 0.1, d * 1.0, 0, h * 0.94, 0, 'top')
      for (let i = 0; i < 3; i++) {
        const x = (i - 1) * w * 0.28
        frontPanel(x, h * 0.4, w * 0.26, h * 0.66, d * 0.43, 'front')
        handle(x, h * 0.62, d * 0.46, 3, false)
      }
      B(w * 0.26, h * 0.015, d * 0.3, -w * 0.24, h * 0.98, 0, 'metal')
      rod([-w * 0.24, h * 0.98, -d * 0.06], [-w * 0.24, h * 1.0, d * 0.1], 1.2, 'metal')
      B(w * 0.06, h * 0.01, d * 0.12, -w * 0.24, h * 0.99, d * 0.12, 'metal')
      C(w * 0.09, h * 0.03, w * 0.28, h * 0.99, 0, 'ceramic')
      break
    }
    case 'l_desk': {
      const top = h * 0.07
      R(w * 0.98, top, d * 0.42, 0, h - top / 2, -d * 0.28, 'top')
      R(w * 0.4, top, d * 0.98, -w * 0.29, h - top / 2, d * 0.27, 'top')
      for (const sx of [-1, 1]) R(w * 0.05, h * 0.92, d * 0.05, sx * w * 0.45, h * 0.46, -d * 0.45, 'metal')
      R(w * 0.05, h * 0.92, d * 0.05, -w * 0.45, h * 0.46, d * 0.45, 'metal')
      R(w * 0.05, h * 0.92, d * 0.05, w * 0.1, h * 0.46, d * 0.45, 'metal')
      R(w * 0.36, h * 0.5, d * 0.36, w * 0.3, h * 0.27, -d * 0.28, 'wood')
      for (let i = 0; i < 2; i++) {
        frontPanel(w * 0.3, h * (0.16 + i * 0.18), w * 0.32, h * 0.15, -d * 0.08, 'front')
        handle(w * 0.3, h * (0.16 + i * 0.18), -d * 0.06, 3, true)
      }
      break
    }
    case 'wall_art': {
      const depth = Math.max(1.2, d * 0.6)
      R(w * 0.98, h * 0.98, depth, 0, h * 0.5, 0, 'wood')
      R(w * 0.86, h * 0.84, depth * 0.5, 0, h * 0.5, d * 0.22, 'accent')
      B(w * 0.9, h * 0.02, depth * 0.3, 0, h * 0.09, d * 0.2, 'trim')
      B(w * 0.9, h * 0.02, depth * 0.3, 0, h * 0.91, d * 0.2, 'trim')
      break
    }
    case 'plant_small': {
      const potH = h * 0.4
      const pot = C(w * 0.34, potH, 0, potH / 2, 0, 'ceramic', true)
      pot.rotation.z = Math.PI
      C(w * 0.31, h * 0.03, 0, potH, 0, 'soil')
      const leaves = 7
      for (let i = 0; i < leaves; i++) {
        const a = (i / leaves) * Math.PI * 2
        const x = Math.cos(a) * w * 0.2
        const z = Math.sin(a) * d * 0.2
        rod([0, potH, 0], [x, h * 0.78, z], 0.7, 'leaf')
        const leaf = part(sphereGeo, w * 0.16, h * 0.11, d * 0.16, x, h * 0.8, z, 'leaf')
        leaf.rotation.z = -(x / Math.max(1, w)) * 0.5
      }
      break
    }
    case 'folding_screen': {
      const pw = w / 3
      for (let i = 0; i < 3; i++) {
        const px = (i - 1) * pw * 0.96
        const pz = i === 1 ? d * 0.16 : -d * 0.16
        for (const sx of [-1, 1]) R(pw * 0.09, h * 0.96, d * 0.5, px + sx * pw * 0.44, h * 0.5, pz, 'wood')
        B(pw * 0.94, h * 0.05, d * 0.5, px, h * 0.05, pz, 'wood')
        B(pw * 0.94, h * 0.05, d * 0.5, px, h * 0.95, pz, 'wood')
        R(pw * 0.8, h * 0.84, Math.max(0.9, d * 0.22), px, h * 0.5, pz, 'linen')
      }
      break
    }
    case 'bean_bag': {
      R(w * 0.96, h * 0.14, d * 0.92, 0, h * 0.08, 0, 'upholstery')
      part(sphereGeo, w * 0.44, h * 0.3, d * 0.44, 0, h * 0.28, d * 0.03, 'upholstery')
      R(w * 0.5, h * 0.36, d * 0.24, 0, h * 0.5, -d * 0.28, 'cushion')
      R(w * 0.26, h * 0.14, d * 0.2, 0, h * 0.64, -d * 0.24, 'accent')
      B(w * 0.9, h * 0.02, d * 0.86, 0, h * 0.01, 0, 'dark')
      break
    }
    case 'corner_shelf': {
      for (const [sx, sz] of [[-1, -1], [1, -1], [1, 1]]) {
        R(w * 0.05, h * 0.98, d * 0.05, sx * w * 0.45, h * 0.49, sz * d * 0.45, 'metal')
      }
      for (let i = 0; i < 5; i++) {
        const y = h * (0.1 + i * 0.2)
        R(w * 0.9, h * 0.02, d * 0.34, 0, y, -d * 0.32, 'wood')
        R(w * 0.34, h * 0.02, d * 0.9, 0, y, d * 0.32, 'wood')
      }
      C(w * 0.05, h * 0.06, -w * 0.2, h * 0.34, -d * 0.32, 'ceramic')
      C(w * 0.045, h * 0.05, w * 0.25, h * 0.74, -d * 0.32, 'accent')
      break
    }
    case 'bunk_bed': {
      for (const sx of [-1, 1]) for (const sz of [-1, 1]) {
        R(w * 0.06, h * 0.96, d * 0.03, sx * w * 0.46, h * 0.48, sz * d * 0.47, 'wood')
      }
      R(w * 0.96, h * 0.05, d * 0.94, 0, h * 0.3, 0, 'wood')
      R(w * 0.9, h * 0.12, d * 0.9, 0, h * 0.39, 0, 'mattress')
      R(w * 0.96, h * 0.05, d * 0.94, 0, h * 0.76, 0, 'wood')
      R(w * 0.9, h * 0.11, d * 0.9, 0, h * 0.84, 0, 'mattress')
      for (const sz of [-1, 1]) R(w * 0.96, h * 0.16, d * 0.03, 0, h * 0.94, sz * d * 0.47, 'wood')
      for (const sx of [-1, 1]) R(w * 0.03, h * 0.52, d * 0.03, sx * w * 0.16, h * 0.4, -d * 0.5, 'metal')
      for (let i = 0; i < 3; i++) B(w * 0.32, h * 0.025, d * 0.03, 0, h * (0.34 + i * 0.16), -d * 0.5, 'metal')
      break
    }
    case 'makeup_stool': {
      for (const sx of [-1, 1]) for (const sz of [-1, 1]) {
        rod([sx * w * 0.32, 0, sz * d * 0.32], [sx * w * 0.3, h * 0.8, sz * d * 0.3], Math.max(1.2, w * 0.055), 'wood')
      }
      B(w * 0.86, h * 0.04, d * 0.86, 0, h * 0.78, 0, 'wood')
      R(w * 0.94, h * 0.14, d * 0.94, 0, h * 0.87, 0, 'cushion')
      break
    }
    case 'wine_rack': {
      R(w * 0.96, h * 0.98, d * 0.9, 0, h * 0.49, 0, 'wood')
      for (let r = 0; r < 4; r++) {
        for (let c = 0; c < 3; c++) {
          const x = (c - 1) * w * 0.27
          const y = h * (0.15 + r * 0.23)
          const bottle = C(w * 0.075, d * 0.62, x, y, d * 0.18, 'glass')
          bottle.rotation.x = Math.PI / 2
        }
        B(w * 0.94, h * 0.015, d * 0.8, 0, h * (0.08 + r * 0.23), 0, 'trim')
      }
      break
    }
    case 'round_stool': {
      C(w * 0.48, h * 0.12, 0, h * 0.9, 0, 'cushion')
      C(w * 0.11, h * 0.72, 0, h * 0.44, 0, 'wood', true)
      C(w * 0.32, h * 0.04, 0, h * 0.12, 0, 'metal')
      for (let i = 0; i < 3; i++) {
        const a = (i / 3) * Math.PI * 2
        rod([0, h * 0.12, 0], [Math.cos(a) * w * 0.3, 0, Math.sin(a) * d * 0.3], 0.9, 'metal')
      }
      break
    }
    case 'bar_counter': {
      R(w * 0.86, h * 0.74, d * 0.7, 0, h * 0.37, -d * 0.04, 'wood')
      R(w * 1.02, h * 0.08, d * 0.96, 0, h * 0.92, 0, 'top')
      for (let i = 0; i < 3; i++) {
        const x = (i - 1) * w * 0.26
        frontPanel(x, h * 0.4, w * 0.24, h * 0.62, d * 0.33, 'front')
        handle(x, h * 0.62, d * 0.36, 3, false)
      }
      B(w * 0.94, h * 0.015, d * 0.12, 0, h * 0.16, d * 0.46, 'metal')
      for (const sx of [-1, 1]) R(w * 0.04, h * 0.16, d * 0.04, sx * w * 0.44, h * 0.08, d * 0.46, 'metal')
      break
    }
    case 'spice_rack': {
      for (const sx of [-1, 1]) B(w * 0.04, h * 0.96, d * 0.06, sx * w * 0.47, h * 0.5, -d * 0.4, 'wood')
      for (let i = 0; i < 3; i++) {
        const y = h * (0.14 + i * 0.3)
        B(w * 0.94, h * 0.03, d * 0.86, 0, y, 0, 'wood')
        for (let k = 0; k < 4; k++) {
          C(w * 0.045, h * 0.14, (k - 1.5) * w * 0.22, y + h * 0.085, 0, k % 2 ? 'ceramic' : 'accent')
        }
      }
      break
    }
    case 'laundry_basket': {
      const basket = C(w * 0.46, h * 0.8, 0, h * 0.4, 0, 'linen', true)
      basket.rotation.z = Math.PI
      C(w * 0.5, h * 0.05, 0, h * 0.8, 0, 'trim')
      part(sphereGeo, w * 0.2, h * 0.12, d * 0.2, -w * 0.12, h * 0.78, 0, 'cushion')
      part(sphereGeo, w * 0.15, h * 0.1, d * 0.15, w * 0.14, h * 0.77, d * 0.04, 'accent')
      break
    }
    case 'towel_ladder': {
      for (const sx of [-1, 1]) rod([sx * w * 0.4, 0, -d * 0.3], [sx * w * 0.34, h * 0.98, d * 0.3], 1, 'wood')
      for (let i = 0; i < 3; i++) {
        const t = 0.3 + i * 0.24
        const z = -d * 0.3 + t * d * 0.6
        rod([-w * 0.35, h * t, z], [w * 0.35, h * t, z], 0.9, 'wood')
      }
      R(w * 0.5, h * 0.18, Math.max(1.2, d * 0.22), 0, h * 0.54, -d * 0.3 + 0.54 * d * 0.6, 'linen')
      break
    }
    case 'standing_desk': {
      const top = h * 0.06
      R(w * 0.98, top, d * 0.92, 0, h - top / 2, 0, 'top')
      for (const sx of [-1, 1]) {
        R(w * 0.07, h * 0.9, d * 0.08, sx * w * 0.4, h * 0.45, -d * 0.32, 'metal')
        R(w * 0.07, h * 0.9, d * 0.08, sx * w * 0.4, h * 0.45, d * 0.32, 'metal')
        B(w * 0.12, h * 0.03, d * 0.72, sx * w * 0.4, h * 0.04, 0, 'metal')
      }
      B(w * 0.34, h * 0.02, d * 0.16, 0, h - top, -d * 0.16, 'dark')
      break
    }
    case 'printer_cabinet': {
      R(w * 0.96, h * 0.6, d * 0.92, 0, h * 0.3, 0, 'wood')
      R(w * 1.02, h * 0.04, d * 0.96, 0, h * 0.62, 0, 'top')
      frontPanel(0, h * 0.31, w * 0.88, h * 0.5, d * 0.46, 'front')
      handle(0, h * 0.42, d * 0.48, 3.4, true)
      R(w * 0.66, h * 0.22, d * 0.62, 0, h * 0.76, -d * 0.02, 'primary')
      B(w * 0.54, h * 0.02, d * 0.42, 0, h * 0.88, d * 0.04, 'dark')
      break
    }
    case 'floor_vase': {
      const belly = C(w * 0.34, h * 0.5, 0, h * 0.3, 0, 'ceramic', true)
      belly.rotation.z = Math.PI
      C(w * 0.15, h * 0.22, 0, h * 0.6, 0, 'ceramic')
      C(w * 0.18, h * 0.03, 0, h * 0.72, 0, 'trim')
      for (let i = 0; i < 5; i++) {
        const a = (i / 5) * Math.PI * 2
        rod([0, h * 0.7, 0], [Math.cos(a) * w * 0.3, h * 0.98, Math.sin(a) * w * 0.3], 0.5, 'wood')
      }
      break
    }
    case 'pendant_lamp': {
      C(w * 0.2, h * 0.06, 0, h * 0.97, 0, 'metal')
      rod([0, h * 0.94, 0], [0, h * 0.64, 0], 0.6, 'metal')
      C(w * 0.52, h * 0.36, 0, h * 0.46, 0, 'shade', true)
      C(w * 0.16, h * 0.06, 0, h * 0.3, 0, 'emitter')
      break
    }
    case 'wall_clock': {
      const thick = Math.max(1.2, d * 0.5)
      const rim = C(w * 0.48, thick, 0, h * 0.5, 0, 'wood')
      rim.rotation.x = Math.PI / 2
      const face = C(w * 0.42, thick * 1.05, 0, h * 0.5, thick * 0.06, 'ceramic')
      face.rotation.x = Math.PI / 2
      B(w * 0.02, h * 0.3, 1, 0, h * 0.52, thick * 0.4, 'dark')
      const hour = B(w * 0.24, h * 0.02, 1, w * 0.06, h * 0.56, thick * 0.42, 'dark')
      hour.rotation.z = 0.35
      break
    }
    case 'aquarium': {
      R(w * 0.94, h * 0.38, d * 0.9, 0, h * 0.19, 0, 'wood')
      R(w * 0.96, h * 0.52, d * 0.92, 0, h * 0.7, 0, 'glass')
      B(w * 0.9, h * 0.07, d * 0.86, 0, h * 0.47, 0, 'soil')
      B(w * 0.9, h * 0.02, d * 0.86, 0, h * 0.7, 0, 'water')
      for (let i = 0; i < 3; i++) {
        rod([(i - 1) * w * 0.2, h * 0.5, -d * 0.06], [(i - 1) * w * 0.2 + w * 0.05, h * 0.76, d * 0.1], 0.5, 'leaf')
      }
      B(w * 0.92, h * 0.03, d * 0.2, 0, h * 0.97, 0, 'emitter')
      break
    }
    case 'pc_speaker': {
      // 台式音箱：圆角箱体 + 低音单元 + 高音单元 + 底座
      R(w * 0.92, h * 0.88, d * 0.9, 0, h * 0.5, 0, 'dark')
      R(w * 0.98, h * 0.06, d * 0.96, 0, h * 0.03, 0, 'metal')
      // 低音单元（大圆圈，下方）
      const woofer = C(w * 0.32, Math.max(0.6, d * 0.05), 0, h * 0.32, d * 0.46, 'dark')
      woofer.rotation.x = Math.PI / 2
      const wooferRing = part(torusGeo, w * 0.32, d * 0.05, 10, 0, h * 0.32, d * 0.47, 'metal')
      wooferRing.rotation.x = Math.PI / 2
      // 高音单元（小圆圈，上方）
      const tweeter = C(w * 0.14, Math.max(0.6, d * 0.05), 0, h * 0.7, d * 0.46, 'accent')
      tweeter.rotation.x = Math.PI / 2
      // 前面板磨砂网罩
      R(w * 0.86, h * 0.8, Math.max(0.5, d * 0.04), 0, h * 0.5, d * 0.44, 'fabric')
      break
    }
    case 'robot_vacuum': {
      // 小米扫地机器人：白色扁平圆盘机身 + 顶部偏后黑色激光雷达 + 前部黑色防撞条
      // 扁平圆盘主体（白色哑光塑料）：C(radius, height, ...) 本身就是圆柱，直接给小 height
      const bodyR = w * 0.46
      const bodyH = h * 0.5
      C(bodyR, bodyH, 0, bodyH / 2, 0, 'ceramic')
      // 顶部圆润上盖（白色，略小略扁）
      C(bodyR * 0.96, h * 0.1, 0, bodyH + h * 0.05, 0, 'ceramic')
      // 顶部偏后黑色圆形激光雷达凸起（小米标志性位置）
      const lidarR = w * 0.11
      C(lidarR, h * 0.22, 0, bodyH + h * 0.1 + h * 0.11, -d * 0.12, 'dark')
      // 激光雷达顶部小圆盖
      C(lidarR * 0.8, h * 0.04, 0, bodyH + h * 0.1 + h * 0.22, -d * 0.12, 'dark')
      // 顶部前排按键区（白色圆角矩形）
      R(w * 0.2, h * 0.03, d * 0.1, 0, bodyH + h * 0.1, d * 0.18, 'ceramic')
      // 电源按键（小圆，彩色）
      C(w * 0.035, h * 0.025, -w * 0.06, bodyH + h * 0.12, d * 0.18, 'accent')
      // 回充按键（小圆，金属色）
      C(w * 0.035, h * 0.025, w * 0.06, bodyH + h * 0.12, d * 0.18, 'metal')
      // 前部黑色防撞条（小米标志性黑色前唇）
      R(w * 0.72, h * 0.14, Math.max(1.5, d * 0.1), 0, bodyH * 0.55, d * 0.38, 'dark')
      // 底部边刷（3 根细杆，浅色金属）
      for (let i = 0; i < 3; i++) {
        const a = (i / 3) * Math.PI * 2 + 0.3
        const ex = Math.cos(a) * w * 0.44
        const ez = Math.sin(a) * d * 0.44
        rod([0, h * 0.06, 0], [ex, h * 0.04, ez], 0.4, 'metal')
      }
      // 底部悬崖传感器小点（前排 3 个黑色圆点）
      for (let i = 0; i < 3; i++) {
        const x = (i - 1) * w * 0.2
        C(w * 0.022, h * 0.02, x, h * 0.04, d * 0.36, 'dark')
      }
      break
    }
    case 'robot_base': {
      // 扫地机器人基站：白色立式基座 + 底部托盘斜坡 + 顶部集尘盒 + 前面板指示灯
      // 底部托盘（机器人驶入区域，黑色凹槽）
      R(w * 0.96, h * 0.06, d * 0.5, 0, h * 0.03, d * 0.22, 'dark')
      // 托盘斜坡（前端缓坡，黑色）
      R(w * 0.9, h * 0.04, d * 0.2, 0, h * 0.02, d * 0.46, 'dark')
      // 后方立式基站主体（白色）
      R(w * 0.88, h * 0.8, d * 0.4, 0, h * 0.06 + h * 0.4, -d * 0.2, 'ceramic')
      // 顶部集尘盒凸起（略高于主体，白色）
      R(w * 0.8, h * 0.14, d * 0.36, 0, h * 0.06 + h * 0.8 + h * 0.07, -d * 0.2, 'ceramic')
      // 前面板指示灯条（竖条，发光）
      R(1.5, h * 0.22, Math.max(0.8, d * 0.03), 0, h * 0.5, d * 0.01, 'emitter')
      // 基站侧面散热栅格（左侧 5 条）
      for (let i = 0; i < 5; i++) {
        B(Math.max(0.8, w * 0.02), h * 0.008, d * 0.22, -w * 0.43, h * (0.25 + i * 0.1), -d * 0.2, 'trim')
      }
      // 托盘充电触点（两个金色小圆点，基站入口内侧）
      C(w * 0.025, h * 0.025, -w * 0.1, h * 0.06, d * 0.02, 'metal')
      C(w * 0.025, h * 0.025, w * 0.1, h * 0.06, d * 0.02, 'metal')
      break
    }
    case 'fridge_double': {
      // 双开门冰箱：宽箱体 + 左右双门 + 中间门缝 + 长条把手 + 底部通风
      const foot = h * 0.035
      R(w * 0.96, h * 0.94, d * 0.96, 0, foot + h * 0.47, 0, 'ceramic')
      // 左门 / 右门
      const doorW = w * 0.46
      for (const side of [-1, 1]) {
        const x = side * w * 0.24
        frontPanel(x, foot + h * 0.5, doorW, h * 0.9, d * 0.49, 'front')
      }
      // 中间门缝
      B(0.8, h * 0.9, 1, 0, foot + h * 0.5, d * 0.51, 'dark')
      // 底部通风栅格
      for (let i = 0; i < 6; i++) B(w * 0.85, h * 0.008, 0.7, 0, foot + h * (0.045 + i * 0.018), d * 0.47, 'dark')
      // 左右长条把手（竖直）
      for (const side of [-1, 1]) {
        R(1.6, h * 0.4, 1.8, side * w * 0.08, foot + h * 0.55, d * 0.53, 'metal')
      }
      // 顶部控制面板
      R(w * 0.2, h * 0.08, d * 0.02, w * 0.2, foot + h * 0.82, d * 0.52, 'screen')
      break
    }
    case 'desktop_pc': {
      // 台式电脑主机：立式机箱 + 侧透面板 + 顶部通风 + 前面板 I/O
      const foot = h * 0.04
      R(w * 0.9, h * 0.92, d * 0.9, 0, foot + h * 0.46, 0, 'dark')
      // 前面板（哑光黑）
      R(w * 0.84, h * 0.88, Math.max(0.8, d * 0.04), 0, foot + h * 0.46, d * 0.46, 'front')
      // 顶部散热栅格
      for (let i = 0; i < 5; i++) B(w * 0.7, h * 0.006, d * 0.1, 0, foot + h * 0.93, (i - 2) * d * 0.12, 'trim')
      // 前面板竖条 RGB 灯
      R(1.2, h * 0.7, Math.max(0.5, d * 0.02), -w * 0.3, foot + h * 0.5, d * 0.48, 'emitter')
      // 电源按键
      C(w * 0.04, Math.max(0.5, d * 0.03), w * 0.32, foot + h * 0.82, d * 0.48, 'metal')
      // 侧透玻璃板（右侧）
      R(Math.max(0.8, d * 0.03), h * 0.78, w * 0.7, w * 0.46, foot + h * 0.48, 0, 'glass')
      break
    }
    case 'air_conditioner': {
      // 壁挂空调：白色机身 + 正面下翻导风板 + 格栅 + 显示屏 + 背板挂架
      R(w * 0.96, h * 0.9, d * 0.88, 0, h * 0.5, 0, 'ceramic')
      R(w * 0.9, h * 0.14, Math.max(0.8, d * 0.14), 0, h * 0.13, d * 0.4, 'front')
      for (let i = 0; i < 5; i++) B(w * 0.014, h * 0.09, d * 0.06, (i - 2) * w * 0.09, h * 0.16, d * 0.42, 'trim')
      R(w * 0.12, h * 0.06, 0.8, w * 0.34, h * 0.3, d * 0.43, 'screen')
      B(w * 0.8, h * 0.015, d * 0.5, 0, h * 0.97, 0, 'dark')
      B(w * 0.7, h * 0.05, 1, 0, h * 0.82, -d * 0.46, 'dark')
      B(w * 0.7, h * 0.05, 1, 0, h * 0.18, -d * 0.46, 'dark')
      break
    }
    case 'electric_fan': {
      // 落地电风扇：圆盘底座 + 立杆 + 圆形网罩 + 三片扇叶 + 电机后盖
      C(w * 0.38, h * 0.045, 0, h * 0.025, 0, 'dark')
      C(w * 0.05, h * 0.78, 0, h * 0.435, 0, 'metal')
      // 网罩（torus 默认在 XY 平面，正面朝向 +Z，无需旋转）
      part(torusGeo, w * 0.46, w * 0.46, 8, 0, h * 0.82, d * 0.24, 'metal')
      for (let i = 0; i < 4; i++) {
        const a = i * Math.PI / 2
        rod([0, h * 0.82, d * 0.24], [Math.cos(a) * w * 0.44, h * 0.82 + Math.sin(a) * w * 0.44, d * 0.24], 0.5, 'metal')
      }
      // 三片扇叶（绕中心 120° 分布）
      for (let i = 0; i < 3; i++) {
        const a = i * Math.PI * 2 / 3
        const blade = R(w * 0.3, h * 0.13, 0.5, 0, 0, 0, 'accent')
        blade.position.set(Math.cos(a) * w * 0.14, h * 0.82 + Math.sin(a) * w * 0.14, d * 0.24)
        blade.rotation.z = a
      }
      // 中心盖（前）与电机后盖：薄圆盘沿 Z 朝向，给 C 小 height 再旋转
      const hub = C(w * 0.07, Math.max(0.8, d * 0.04), 0, h * 0.82, d * 0.26, 'dark')
      hub.rotation.x = Math.PI / 2
      const motor = C(w * 0.16, Math.max(0.8, d * 0.05), 0, h * 0.82, -d * 0.08, 'ceramic')
      motor.rotation.x = Math.PI / 2
      break
    }
    case 'air_purifier': {
      // 空气净化器：圆柱机身 + 顶部出风环 + 正面圆形显示
      C(w * 0.45, h * 0.05, 0, h * 0.025, 0, 'dark')
      C(w * 0.44, h * 0.8, 0, h * 0.05 + h * 0.4, 0, 'ceramic')
      C(w * 0.45, h * 0.12, 0, h * 0.85 + h * 0.06, 0, 'dark')
      const dial = C(w * 0.12, Math.max(0.6, d * 0.04), 0, h * 0.6, d * 0.43, 'dark')
      dial.rotation.x = Math.PI / 2
      const dialScreen = C(w * 0.07, Math.max(0.5, d * 0.03), 0, h * 0.6, d * 0.44, 'screen')
      dialScreen.rotation.x = Math.PI / 2
      break
    }
    case 'humidifier': {
      // 桌面加湿器：下部透明水箱 + 上部雾化头 + 顶部出雾口 + 侧水位窗
      C(w * 0.44, h * 0.55, 0, h * 0.275, 0, 'glass')
      C(w * 0.42, h * 0.1, 0, h * 0.6, 0, 'ceramic')
      C(w * 0.32, h * 0.3, 0, h * 0.76, 0, 'ceramic')
      C(w * 0.1, h * 0.08, 0, h * 0.95, 0, 'dark')
      R(0.8, h * 0.28, 0.6, w * 0.41, h * 0.27, 0, 'water')
      break
    }
    case 'clothes_dryer': {
      // 烘干机：白色机身 + 顶部控制条 + 旋钮/显示屏 + 圆形舱门与拉手
      const foot = h * 0.035
      feet4(w * 0.12, d * 0.1, foot, foot / 2, 'rubber')
      R(w * 0.96, h * 0.9, d * 0.95, 0, foot + h * 0.45, 0, 'ceramic')
      R(w * 0.93, h * 0.14, d * 0.035, 0, foot + h * 0.84, d * 0.49, 'front')
      C(w * 0.05, 1.5, -w * 0.2, foot + h * 0.84, d * 0.52, 'metal')
      C(w * 0.035, 1.2, -w * 0.02, foot + h * 0.84, d * 0.52, 'accent')
      R(w * 0.14, h * 0.07, d * 0.025, w * 0.3, foot + h * 0.84, d * 0.52, 'screen')
      part(torusGeo, w * 0.36, h * 0.3, 16, 0, foot + h * 0.42, d * 0.5, 'dark')
      const glass = part(cylinderGeo, w * 0.26, d * 0.025, h * 0.22, 0, foot + h * 0.42, d * 0.48, 'glass')
      glass.rotation.x = Math.PI / 2
      R(1.4, h * 0.18, 1.5, w * 0.3, foot + h * 0.42, d * 0.52, 'metal')
      break
    }
    case 'water_heater': {
      // 储水式电热水器：横置圆柱水箱 + 两端封头 + 温控旋钮 + 进出水管 + 背板挂架
      const tank = C(w * 0.32, w * 0.84, 0, h * 0.48, 0, 'ceramic')
      tank.rotation.z = Math.PI / 2
      for (const sx of [-1, 1]) {
        const cap = C(w * 0.24, 1.2, sx * w * 0.43, h * 0.48, 0, 'metal')
        cap.rotation.z = Math.PI / 2
      }
      const dial = C(w * 0.1, Math.max(0.8, d * 0.04), 0, h * 0.28, d * 0.42, 'metal')
      dial.rotation.x = Math.PI / 2
      const led = C(w * 0.03, Math.max(0.6, d * 0.03), w * 0.22, h * 0.28, d * 0.42, 'accent')
      led.rotation.x = Math.PI / 2
      for (const sx of [-1, 1]) C(w * 0.05, h * 0.18, sx * w * 0.2, h * 0.09, d * 0.15, 'metal')
      B(w * 0.7, h * 0.1, 1, 0, h * 0.62, -d * 0.48, 'dark')
      B(w * 0.7, h * 0.1, 1, 0, h * 0.16, -d * 0.48, 'dark')
      break
    }
    case 'water_purifier': {
      // 落地净水器：白色机身 + 顶部透明水箱 + 出水嘴 + 接水盘 + 触控面板
      const foot = h * 0.05
      feet4(w * 0.16, d * 0.12, foot, foot / 2, 'dark')
      R(w * 0.9, h * 0.62, d * 0.86, 0, foot + h * 0.33, 0, 'ceramic')
      R(w * 0.74, h * 0.3, d * 0.7, 0, foot + h * 0.62 + h * 0.15, 0, 'glass')
      C(w * 0.1, h * 0.03, 0, foot + h * 0.955, 0, 'metal')
      B(w * 0.22, h * 0.07, d * 0.26, 0, foot + h * 0.32, d * 0.3, 'dark')
      C(w * 0.06, h * 0.05, 0, foot + h * 0.24, d * 0.38, 'metal')
      R(w * 0.56, h * 0.05, d * 0.5, 0, foot + h * 0.05, d * 0.06, 'dark')
      R(w * 0.3, h * 0.12, 0.8, 0, foot + h * 0.5, d * 0.43, 'screen')
      break
    }
    case 'electric_kettle': {
      // 电热水壶：底座 + 下宽上窄壶身 + 壶盖与盖钮 + 壶嘴 + 侧把手 + 指示灯
      C(w * 0.46, h * 0.09, 0, h * 0.045, 0, 'dark')
      C(w * 0.38, h * 0.55, 0, h * 0.32, 0, 'metal', true)
      C(w * 0.2, h * 0.06, 0, h * 0.62, 0, 'dark')
      C(w * 0.06, h * 0.05, 0, h * 0.68, 0, 'accent')
      rod([0, h * 0.5, d * 0.3], [0, h * 0.66, d * 0.44], 1.1, 'metal')
      R(1.8, h * 0.5, 2, 0, h * 0.36, -d * 0.42, 'dark')
      const led = C(w * 0.04, Math.max(0.5, d * 0.03), w * 0.2, h * 0.09, d * 0.28, 'accent')
      led.rotation.x = Math.PI / 2
      break
    }
    case 'rice_cooker': {
      // 电饭煲：矮圆机身 + 上翻盖与盖钮 + 正面显示条
      C(w * 0.46, h * 0.76, 0, h * 0.4, 0, 'ceramic')
      C(w * 0.48, h * 0.16, 0, h * 0.84, 0, 'metal')
      C(w * 0.08, h * 0.06, 0, h * 0.97, 0, 'dark')
      R(w * 0.34, h * 0.12, 0.8, 0, h * 0.42, d * 0.46, 'dark')
      B(w * 0.02, h * 0.015, d * 0.2, 0, h * 0.93, 0, 'trim')
      break
    }
    case 'coffee_machine': {
      // 意式咖啡机：深色机身 + 顶部水箱 + 双出水口 + 杯座与杯子 + 控制面板
      R(w * 0.94, h * 0.96, d * 0.9, 0, h * 0.48, 0, 'dark')
      R(w * 0.72, h * 0.16, d * 0.7, 0, h * 0.9, -d * 0.06, 'glass')
      for (const sx of [-1, 1]) B(w * 0.1, h * 0.05, d * 0.18, sx * w * 0.1, h * 0.56, d * 0.24, 'metal')
      R(w * 0.7, h * 0.03, d * 0.5, 0, h * 0.3, d * 0.14, 'metal')
      C(w * 0.1, h * 0.16, 0, h * 0.4, d * 0.14, 'ceramic')
      R(w * 0.4, h * 0.14, 0.8, w * 0.22, h * 0.66, d * 0.45, 'front')
      C(w * 0.035, 1, w * 0.14, h * 0.66, d * 0.47, 'metal')
      C(w * 0.035, 1, w * 0.28, h * 0.66, d * 0.47, 'accent')
      R(w * 0.12, h * 0.06, 0.6, w * 0.22, h * 0.78, d * 0.45, 'screen')
      break
    }
    case 'sofa_chesterfield': {
      feet4(w * 0.11, d * 0.1, h * 0.1, h * 0.05, 'wood')
      R(w * 0.94, h * 0.25, d * 0.84, 0, h * 0.23, d * 0.04, 'upholstery')
      R(w * 0.74, h * 0.46, d * 0.16, 0, h * 0.61, -d * 0.37, 'upholstery')
      rod([-w * 0.36, h * 0.82, -d * 0.37], [w * 0.36, h * 0.82, -d * 0.37], h * 0.1, 'upholstery')
      for (const sx of [-1, 1]) {
        const arm = C(h * 0.14, d * 0.72, sx * w * 0.43, h * 0.48, d * 0.05, 'upholstery')
        arm.rotation.x = Math.PI / 2
      }
      for (let i = 0; i < 3; i++) {
        const x = (i - 1) * w * 0.25
        R(w * 0.24, h * 0.14, d * 0.58, x, h * 0.39, d * 0.12, 'cushion')
      }
      for (let row = 0; row < 2; row++) {
        for (let col = 0; col < 5; col++) {
          part(sphereGeo, w * 0.009, h * 0.012, d * 0.008,
            (col - 2) * w * 0.12 + (row ? w * 0.06 : 0), h * (0.53 + row * 0.15), -d * 0.278, 'accent')
        }
      }
      R(w * 0.17, h * 0.18, d * 0.13, -w * 0.25, h * 0.62, -d * 0.16, 'linen')
      R(w * 0.17, h * 0.18, d * 0.13, w * 0.25, h * 0.62, -d * 0.16, 'accent')
      break
    }
    case 'chaise_lounge': {
      feet4(w * 0.13, d * 0.07, h * 0.1, h * 0.05, 'wood')
      R(w * 0.94, h * 0.18, d * 0.94, 0, h * 0.22, 0, 'upholstery')
      R(w * 0.84, h * 0.16, d * 0.78, 0, h * 0.39, d * 0.05, 'cushion')
      const back = R(w * 0.84, h * 0.42, d * 0.14, 0, h * 0.64, -d * 0.38, 'upholstery')
      back.rotation.x = -0.16
      R(w * 0.14, h * 0.32, d * 0.7, -w * 0.43, h * 0.48, -d * 0.05, 'upholstery')
      const bolster = C(h * 0.09, w * 0.62, 0, h * 0.68, -d * 0.28, 'cushion')
      bolster.rotation.z = Math.PI / 2
      R(w * 0.36, h * 0.18, d * 0.16, w * 0.12, h * 0.57, -d * 0.2, 'accent')
      break
    }
    case 'wardrobe_sliding': {
      const foot = h * 0.025
      feet4(w * 0.08, d * 0.1, foot, foot / 2, 'metal')
      R(w * 0.96, h * 0.92, d * 0.92, 0, foot + h * 0.47, 0, 'wood')
      B(w * 0.98, h * 0.025, d * 0.96, 0, h * 0.975, 0, 'top')
      for (let i = 0; i < 3; i++) {
        const x = (i - 1) * w * 0.315
        const z = d * (i === 1 ? 0.5 : 0.47)
        frontPanel(x, h * 0.5, w * 0.305, h * 0.84, z, i === 1 ? 'primary' : 'front')
        R(1.3, h * 0.24, 1.3, x + w * 0.1, h * 0.5, z + d * 0.025, 'metal')
        B(w * 0.26, h * 0.008, 0.7, x, h * 0.83, z + d * 0.015, 'trim')
      }
      for (const y of [h * 0.075, h * 0.925]) B(w * 0.94, h * 0.012, 1, 0, y, d * 0.515, 'metal')
      break
    }
    case 'dining_table_marble': {
      for (const sx of [-1, 1]) {
        R(w * 0.075, h * 0.78, d * 0.68, sx * w * 0.32, h * 0.43, 0, 'ceramic')
        B(w * 0.12, h * 0.035, d * 0.76, sx * w * 0.32, h * 0.035, 0, 'metal')
      }
      B(w * 0.64, h * 0.07, d * 0.08, 0, h * 0.18, 0, 'ceramic')
      R(w * 0.9, h * 0.08, d * 0.82, 0, h * 0.83, 0, 'trim')
      R(w * 0.99, h * 0.12, d * 0.98, 0, h * 0.94, 0, 'top')
      rod([-w * 0.38, h * 1.002, -d * 0.18], [w * 0.3, h * 1.002, d * 0.12], 0.35, 'trim')
      rod([-w * 0.12, h * 1.003, d * 0.3], [w * 0.4, h * 1.003, -d * 0.24], 0.25, 'trim')
      break
    }
    case 'kitchen_cart': {
      for (const sx of [-1, 1]) for (const sz of [-1, 1]) {
        const x = sx * w * 0.38, z = sz * d * 0.34
        const wheel = C(h * 0.055, 1.8, x, h * 0.06, z, 'rubber')
        wheel.rotation.z = Math.PI / 2
        rod([x, h * 0.1, z], [x, h * 0.88, z], 1.5, 'metal')
      }
      for (const y of [h * 0.25, h * 0.52]) R(w * 0.88, h * 0.035, d * 0.78, 0, y, 0, 'wood')
      R(w * 0.82, h * 0.18, d * 0.72, 0, h * 0.72, 0, 'wood')
      frontPanel(0, h * 0.72, w * 0.75, h * 0.15, d * 0.38, 'front')
      handle(0, h * 0.73, d * 0.41, w * 0.22, true)
      R(w * 0.98, h * 0.09, d * 0.96, 0, h * 0.945, 0, 'top')
      for (const sz of [-1, 1]) rod([w * 0.43, h * 0.78, sz * d * 0.3], [w * 0.52, h * 0.78, sz * d * 0.3], 1.2, 'metal')
      rod([w * 0.52, h * 0.78, -d * 0.3], [w * 0.52, h * 0.78, d * 0.3], 1.5, 'metal')
      break
    }
    case 'desk_double': {
      const topY = h * 0.9
      R(w * 0.98, h * 0.1, d * 0.98, 0, topY, 0, 'top')
      for (const sx of [-1, 1]) {
        const x = sx * w * 0.36
        R(w * 0.22, h * 0.68, d * 0.76, x, h * 0.39, 0, 'wood')
        for (let i = 0; i < 2; i++) {
          const y = h * (0.27 + i * 0.29)
          frontPanel(x, y, w * 0.19, h * 0.23, d * 0.4, 'front')
          handle(x, y, d * 0.43, w * 0.07, true)
        }
      }
      B(w * 0.43, h * 0.3, d * 0.04, 0, h * 0.57, -d * 0.36, 'wood')
      for (const sx of [-1, 1]) {
        const x = sx * w * 0.23
        R(w * 0.24, h * 0.18, d * 0.025, x, topY + h * 0.12, -d * 0.17, 'dark')
        R(w * 0.21, h * 0.145, d * 0.012, x, topY + h * 0.12, -d * 0.15, 'screen')
        rod([x, topY + h * 0.04, -d * 0.17], [x, topY + h * 0.07, -d * 0.17], 1, 'metal')
        R(w * 0.18, h * 0.018, d * 0.18, x, topY + h * 0.065, d * 0.16, 'accent')
      }
      break
    }
    case 'bookshelf_ladder': {
      for (const sx of [-1, 1]) {
        rod([sx * w * 0.43, 0, d * 0.36], [sx * w * 0.34, h, -d * 0.32], 1.8, 'wood')
      }
      for (let i = 0; i < 5; i++) {
        const t = 0.1 + i * 0.18
        const y = h * t
        const sideX = w * (0.43 - 0.09 * t)
        const sideZ = d * (0.36 - 0.68 * t)
        const shelfW = sideX * 2 + w * 0.05
        const shelfD = d * (0.92 - i * 0.09)
        R(shelfW, h * 0.025, shelfD, 0, y, sideZ, 'top')
        if (i < 3) {
          for (let k = 0; k < 3; k++) {
            const bookH = h * (0.09 + ((i + k) % 3) * 0.015)
            R(shelfW * 0.09, bookH, shelfD * 0.25,
              (k - 1) * shelfW * 0.13 - shelfW * 0.2, y + h * 0.02 + bookH / 2,
              sideZ + shelfD * 0.2, 'book', ['#7b4b3a', '#526b62', '#c49a62'][(i + k) % 3])
          }
        }
      }
      rod([-w * 0.36, h * 0.94, -d * 0.27], [w * 0.36, h * 0.94, -d * 0.27], 1.4, 'wood')
      break
    }
    case 'bathtub_freestanding': {
      part(sphereGeo, w * 0.5, h * 0.36, d * 0.5, 0, h * 0.42, 0, 'ceramic')
      const rim = part(torusGeo, w * 0.43, d * 0.45, Math.max(8, h * 0.35), 0, h * 0.77, 0, 'ceramic')
      rim.rotation.x = Math.PI / 2
      part(cylinderGeo, w * 0.39, h * 0.015, d * 0.41, 0, h * 0.765, 0, 'ceramic')
      part(cylinderGeo, w * 0.34, h * 0.012, d * 0.36, 0, h * 0.778, 0, 'water')
      C(w * 0.06, h * 0.035, w * 0.58, h * 0.02, -d * 0.24, 'metal')
      rod([w * 0.58, h * 0.04, -d * 0.24], [w * 0.58, h * 0.94, -d * 0.24], 1.4, 'metal')
      rod([w * 0.58, h * 0.94, -d * 0.24], [w * 0.36, h * 0.94, -d * 0.24], 1.4, 'metal')
      rod([w * 0.36, h * 0.94, -d * 0.24], [w * 0.36, h * 0.84, -d * 0.24], 1.4, 'metal')
      C(w * 0.035, h * 0.04, w * 0.58, h * 0.67, -d * 0.19, 'accent')
      break
    }
    case 'mirror_cabinet': {
      R(w * 0.98, h * 0.94, d * 0.9, 0, h * 0.5, 0, 'wood')
      for (const sx of [-1, 1]) {
        const x = sx * w * 0.235
        R(w * 0.44, h * 0.78, Math.max(0.8, d * 0.06), x, h * 0.54, d * 0.48, 'glass')
        R(1.2, h * 0.2, 1.2, sx * w * 0.035, h * 0.5, d * 0.54, 'metal')
        for (const y of [h * 0.14, h * 0.94]) B(w * 0.44, h * 0.015, 0.8, x, y, d * 0.5, 'trim')
      }
      R(w * 0.9, h * 0.05, d * 0.82, 0, h * 0.075, 0, 'top')
      C(w * 0.045, h * 0.1, -w * 0.28, h * 0.15, 0, 'ceramic')
      C(w * 0.035, h * 0.08, w * 0.27, h * 0.14, 0, 'accent')
      break
    }
    case 'floor_lamp_arc': {
      C(d * 0.32, h * 0.045, -w * 0.34, h * 0.025, 0, 'metal')
      const points = [
        [-w * 0.34, h * 0.05, 0], [-w * 0.34, h * 0.72, 0],
        [-w * 0.3, h * 0.85, 0], [-w * 0.16, h * 0.95, 0],
        [w * 0.06, h * 0.98, 0], [w * 0.27, h * 0.9, 0], [w * 0.32, h * 0.79, 0],
      ]
      for (let i = 1; i < points.length; i++) rod(points[i - 1], points[i], Math.max(0.8, w * 0.012), 'metal')
      part(sphereGeo, w * 0.17, h * 0.12, d * 0.32, w * 0.32, h * 0.69, 0, 'shade')
      C(w * 0.12, h * 0.018, w * 0.32, h * 0.59, 0, 'emitter')
      break
    }
    case 'pendant_lamp_globe': {
      C(w * 0.18, h * 0.06, 0, h * 0.97, 0, 'metal')
      rod([0, h * 0.94, 0], [0, h * 0.66, 0], 0.6, 'metal')
      C(w * 0.12, h * 0.08, 0, h * 0.72, 0, 'metal')
      part(sphereGeo, w * 0.38, h * 0.28, d * 0.38, 0, h * 0.43, 0, 'glass')
      part(sphereGeo, w * 0.16, h * 0.13, d * 0.16, 0, h * 0.43, 0, 'emitter')
      const ring = part(torusGeo, w * 0.39, d * 0.39, Math.max(3, h * 0.08), 0, h * 0.43, 0, 'metal')
      ring.rotation.x = Math.PI / 2
      break
    }
    case 'plant_cactus': {
      const pot = C(w * 0.34, h * 0.24, 0, h * 0.12, 0, 'ceramic', true)
      pot.rotation.z = Math.PI
      C(w * 0.3, h * 0.025, 0, h * 0.245, 0, 'soil')
      C(w * 0.14, h * 0.56, 0, h * 0.53, 0, 'leaf')
      part(sphereGeo, w * 0.14, h * 0.1, d * 0.14, 0, h * 0.81, 0, 'leaf')
      rod([-w * 0.1, h * 0.48, 0], [-w * 0.3, h * 0.48, 0], w * 0.085, 'leaf')
      rod([-w * 0.3, h * 0.48, 0], [-w * 0.3, h * 0.68, 0], w * 0.085, 'leaf')
      part(sphereGeo, w * 0.085, h * 0.06, d * 0.085, -w * 0.3, h * 0.68, 0, 'leaf')
      rod([w * 0.1, h * 0.6, 0], [w * 0.3, h * 0.6, 0], w * 0.085, 'leaf')
      rod([w * 0.3, h * 0.6, 0], [w * 0.3, h * 0.77, 0], w * 0.085, 'leaf')
      part(sphereGeo, w * 0.085, h * 0.06, d * 0.085, w * 0.3, h * 0.77, 0, 'leaf')
      part(sphereGeo, w * 0.06, h * 0.035, d * 0.06, 0, h * 0.92, 0, 'accent')
      break
    }
    default:
      return null
  }

  return root
}
