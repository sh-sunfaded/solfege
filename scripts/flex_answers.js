#!/usr/bin/env node
// フレックスボックスの既知答案 examples/i5/answers/*.txt を、Chromium に測らせて埋める。
//
//   node scripts/flex_answers.js [ファイル...]       答え (「|」の右) を書き直す。既定は answers のすべて
//   node scripts/flex_answers.js --check [ファイル...]  コミット済みの答えと同じになるかだけを調べる
//   node scripts/flex_answers.js --random N SEED ファイル  でたらめな例を N 件作って書く (答えも埋める)
//
// differs.txt だけは、ブラウザーと違う結果になると分かっている例を集めたもので、答えは Yoga のもの。書き直さず、
// どの例も Chromium の答えと本当に違うことを調べる。images.txt (画像の大きさ) は決まりが CSS と違い、答えを手で書いているので扱わない。
//
// 答えは、レイアウトの実装 (Yoga) とは別に作られた CSS の実装から取る。Playwright (`require('playwright')`) が要る。
//
// 例の書き方 (字下げ 2 つで入れ子):
//   = 見出し
//   @ 幅 高さ                       画面の大きさ。省くと 400 300
//   box width=100 padding=10%       プロパティの名前は solfege-ui と同じ。長さは px、% を付けると割合、auto
//     text 30,20,40x14 margin=5     幅 30・20・40 の語が並ぶ文字。高さは 10 (x14 のように変えられる)
// 答えは「| x y 幅 高さ」。位置は画面の左上から、画面上の角を画素に丸めたもの。切り取る入れ物には「/ 中身の幅 高さ」が続く。
// 消えている要素 (display=none とその子孫) は「-」。
'use strict'
const fs = require('fs')
const path = require('path')
const { chromium } = require('playwright')

const DIR = path.join(__dirname, '../examples/i5/answers')
const EDGES = ['Left', 'Top', 'Right', 'Bottom']
const kebab = s => s.replace(/[A-Z]/g, c => '-' + c.toLowerCase())
const ALIGN = { start: 'flex-start', center: 'center', end: 'flex-end', stretch: 'stretch', baseline: 'baseline', auto: 'auto',
  spaceBetween: 'space-between', spaceAround: 'space-around', spaceEvenly: 'space-evenly' }
const len = v => (v === 'auto' || v.endsWith('%') ? v : v + 'px')

/** 1 つの指定を CSS の宣言にする。 */
function css(name, v) {
  switch (name) {
    case 'flexDirection': return `flex-direction:${kebab(v)}`
    case 'flexWrap': return `flex-wrap:${kebab(v)}`
    case 'justifyContent': case 'alignItems': case 'alignSelf': case 'alignContent': {
      if (!(v in ALIGN)) throw new Error(`${name}=${v}`)
      return `${kebab(name)}:${ALIGN[v]}`
    }
    case 'flexGrow': case 'flexShrink': return `${kebab(name)}:${v}`
    case 'aspectRatio': return `aspect-ratio:${v}`
    case 'position': case 'display': return `${name}:${v}`
    case 'borderWidth': return `border-width:${v}px`
    case 'overflow': case 'scrollAxis': return 'overflow:hidden' // どちらもスクロールできる入れ物。つまみの幅は取らない
    case 'maxWidth': case 'maxHeight': return `${kebab(name)}:${v === 'auto' ? 'none' : len(v)}`
    case 'minWidth': case 'minHeight': return `${kebab(name)}:${v === 'auto' ? '0' : len(v)}`
    case 'paddingX': case 'marginX': return ['Left', 'Right'].map(e => `${name.slice(0, -1)}-${e.toLowerCase()}:${len(v)}`).join(';')
    case 'paddingY': case 'marginY': return ['Top', 'Bottom'].map(e => `${name.slice(0, -1)}-${e.toLowerCase()}:${len(v)}`).join(';')
    default:
      if (/^(width|height|flexBasis|rowGap|columnGap|gap|padding|margin|left|top|right|bottom|(padding|margin)(Left|Top|Right|Bottom))$/.test(name))
        return `${kebab(name)}:${len(v)}`
      throw new Error(`知らない指定: ${name}=${v}`)
  }
}

/** ファイルを行ごとに読む。行の番号と答えの対応を保つために、木は行の並びのまま持つ。 */
function parse(text) {
  const cases = []
  const lines = text.split('\n').map(l => (/^[#=]/.test(l) ? l : l.replace(/\s*\|.*$/, '')).trimEnd())
  lines.forEach((l, i) => {
    if (l === '' || l.startsWith('#')) return
    if (l.startsWith('=')) cases.push({ name: l.slice(1).trim(), size: [400, 300], nodes: [] })
    else if (l.startsWith('@')) cases[cases.length - 1].size = l.slice(1).trim().split(' ').map(Number)
    else {
      const [kind, ...rest] = l.trim().split(' ')
      const n = { line: i, depth: (l.length - l.trimStart().length) / 2, kind, words: kind === 'text' ? rest.shift() : '', props: rest.map(a => a.split('=')) }
      cases[cases.length - 1].nodes.push(n)
    }
  })
  return { lines, cases }
}

function html(c) {
  let out = `<div class="s" style="width:${c.size[0]}px;height:${c.size[1]}px">`
  let depth = 0
  c.nodes.forEach((n, i) => {
    if (i > 0) out += '</div>'.repeat(depth - n.depth + 1)
    depth = n.depth
    const style = (n.kind === 'row' ? ['flex-direction:row'] : []).concat(n.props.map(([k, v]) => css(k, v))).join(';')
    out += `<div class="n ${n.kind === 'text' ? 't' : 'b'}" style="${style}">`
    if (n.kind === 'text') for (const w of n.words.split(',').filter(w => w !== '')) {
      const [a, b] = w.split('x')
      out += `<i style="width:${a}px;height:${b || 10}px"></i>`
    }
  })
  return out + '</div>'.repeat(depth + 1) + '</div>'
}

const PAGE = `<!doctype html><meta charset=utf-8><style>
*{margin:0;padding:0;box-sizing:border-box}
.s{position:absolute;left:0;top:0;display:flex;flex-direction:column;align-items:stretch}
.n{position:relative;flex-shrink:0;min-width:0;min-height:0;border:0 solid}
.b{display:flex;flex-direction:column;align-items:stretch;align-content:flex-start}
.t{display:block;font-size:0;line-height:0}
i{display:inline-block}
</style><body></body>`

/** 例を 1 つずつ測る。戻り値は、行ごとの答えと、丸めの境目 (.5) に近すぎて答えが定まらない例の番号。 */
async function measure(page, cases) {
  const raw = await page.evaluate(list => list.map(html => {
    document.body.innerHTML = html
    return [...document.querySelectorAll('.n')].map(e => {
      const b = e.getBoundingClientRect()
      return e.getClientRects().length > 0 && [b.left, b.top, b.right, b.bottom, e.scrollWidth, e.scrollHeight]
    })
  }), cases.map(html))
  const vague = new Set()
  const answers = raw.map((rects, k) => rects.map((rect, i) => {
    if (!rect) return '-'
    const [l, t, r, b, sw, sh] = rect
    const n = cases[k].nodes[i]
    const snap = v => {
      const f = v - Math.floor(v)
      if (Math.abs(f - 0.5) < 0.05) vague.add(k)
      return Math.floor(v + 0.5)
    }
    const [x, y] = [snap(l), snap(t)]
    const own = `${x} ${y} ${snap(r) - x} ${snap(b) - y}`
    const clips = n.props.some(([p, v]) => (p === 'overflow' && v === 'hidden') || (p === 'scrollAxis' && v !== 'none'))
    return clips ? `${own} / ${sw} ${sh}` : own
  }))
  return { answers, vague }
}

function render({ lines, cases }, answers) {
  const out = lines.slice()
  cases.forEach((c, k) => {
    const wide = Math.max(...c.nodes.map(n => width(lines[n.line])))
    c.nodes.forEach((n, i) => { out[n.line] = lines[n.line] + ' '.repeat(wide - width(lines[n.line]) + 2) + '| ' + answers[k][i] })
  })
  return out.join('\n')
}
const width = s => [...s].reduce((a, c) => a + (c.codePointAt(0) > 0xff ? 2 : 1), 0)

/** でたらめな例。ブラウザーと Yoga で考え方が違うと分かっているものは作らない (SPEC §6.1 の「CSS と違う所」)。
  *
  * wide / tall は、その向きの大きさが中身によらずに決まっているか。割合と折り返す文字は、決まっている所にだけ置く。 */
function random(count, seed) {
  let s = seed >>> 0
  const next = n => {
    s = (Math.imul(s, 1664525) + 1013904223) >>> 0
    return Math.floor((s / 4294967296) * n)
  }
  const pick = a => a[next(a.length)]
  const px = () => pick([10, 16, 24, 30, 44, 60, 80, 120])
  const small = () => pick([2, 4, 6, 8, 12])
  function node(depth, out, parent) {
    const leaf = depth >= 4 || next(100) < 25 + depth * 15
    const text = leaf && next(3) === 0
    const p = []
    const add = (chance, name, f) => {
      if (next(100) >= chance) return undefined
      const v = f()
      p.push(`${name}=${v}`)
      return v
    }
    const me = { row: next(2) === 0, wrap: false, align: 'stretch', wide: false, tall: false }
    const root = depth === 0
    const absolute = !root && next(100) < 8
    const size = known => () => (known && next(100) < 35 ? pick(['25%', '50%', '100%']) : px())
    const width = text ? undefined : add(leaf ? 60 : 35, 'width', size(parent.wide))
    const height = text ? undefined : add(leaf ? 60 : 30, 'height', size(parent.tall))
    let flexes = false
    let align = parent.align
    if (absolute) {
      p.push('position=absolute')
      add(70, pick(['left', 'right']), () => pick(parent.wide ? [0, 5, 20, '10%'] : [0, 5, 20]))
      add(70, pick(['top', 'bottom']), () => pick(parent.tall ? [0, 5, 20, '10%'] : [0, 5, 20]))
    } else if (!root) {
      const grows = add(25, 'flexGrow', () => pick([1, 1, 2, 3])) !== undefined
      const shrinks = add(25, 'flexShrink', () => pick([1, 1, 2])) !== undefined
      const basis = add(8, 'flexBasis', () => pick((parent.row ? parent.wide : parent.tall) ? [0, 40, '50%'] : [0, 40])) !== undefined
      flexes = grows || shrinks || basis
      align = add(12, 'alignSelf', () => pick(['start', 'center', 'end', 'stretch'])) || align
      if (next(100) < 8) add(100, pick(['left', 'top', 'right', 'bottom']), () => pick([5, 12, -8]))
    }
    const margin = add(20, 'margin', small)
    const own = pick(['marginLeft', 'marginTop', 'marginRight', 'marginBottom'])
    add(8, own, () => (margin === undefined && !parent.wrap && !absolute && next(2) ? 'auto' : small()))
    const pushed = p.length > 0 && p[p.length - 1].endsWith('=auto')
    const known = (v, main, base) => (v === undefined ? !main && !absolute && !parent.wrap && align === 'stretch' && base && !pushed : !(main && flexes) && (!String(v).endsWith('%') || base))
    me.wide = known(width, parent.row, parent.wide)
    me.tall = known(height, !parent.row, parent.tall)
    // 最小と最大は、大きさを決めていない向きにだけ付ける
    if (width === undefined && !flexes) {
      add(12, 'minWidth', () => pick([10, 24, 30]))
      if (add(12, 'maxWidth', () => pick([44, 80, 120])) !== undefined && text) me.wide = false
    }
    if (height === undefined && !flexes) {
      add(8, 'minHeight', () => pick([10, 24, 30]))
      if (!text) add(8, 'maxHeight', () => pick([44, 80, 120]))
    }
    add(20, 'padding', () => pick(parent.wide ? [small(), small(), '10%'] : [small()]))
    add(12, 'borderWidth', () => pick([1, 2, 4]))
    add(3, 'display', () => 'none')
    if (!leaf) {
      add(45, 'justifyContent', () => pick(['center', 'end', 'spaceBetween', 'spaceAround', 'spaceEvenly']))
      me.align = add(45, 'alignItems', () => pick(['start', 'center', 'end'])) || 'stretch'
      add(20, 'gap', small)
      if (next(100) < 18) {
        me.wrap = true
        p.push('flexWrap=wrap')
        if (me.align !== 'stretch') add(40, 'alignContent', () => pick(['center', 'end', 'stretch', 'spaceBetween', 'spaceAround', 'spaceEvenly']))
      }
      add(12, 'overflow', () => 'hidden')
    }
    const words = () => Array.from({ length: me.wide ? 1 + next(8) : 1 }, () => pick([8, 14, 20, 33])).join(',')
    out.push('  '.repeat(depth) + [text ? 'text ' + words() : me.row ? 'row' : 'box', ...p].join(' '))
    if (!leaf) for (let i = 1 + next(4); i > 0; i--) node(depth + 1, out, me)
  }
  const out = []
  for (let k = 1; k <= count; k++) {
    out.push(`= #${k}`)
    node(0, out, { row: false, wrap: false, align: 'stretch', wide: true, tall: true })
    out.push('')
  }
  return out
}

async function main() {
  const args = process.argv.slice(2)
  const browser = await chromium.launch()
  const page = await browser.newPage({ viewport: { width: 1000, height: 1000 }, deviceScaleFactor: 1 })
  await page.setContent(PAGE)
  let failed = false
  if (args[0] === '--random') {
    const [count, seed, file] = [Number(args[1]), Number(args[2]), args[3]]
    const doc = parse(random(count * 2, seed).join('\n'))
    const { answers, vague } = await measure(page, doc.cases)
    const kept = doc.cases.map((c, k) => k).filter(k => !vague.has(k)).slice(0, count)
    const head = `# でたらめに作った例。scripts/flex_answers.js --random ${count} ${seed} が作る (手で直さない)。\n# 答えは Chromium ${browser.version()}。書き方は scripts/flex_answers.js にある。\n\n`
    const all = render(doc, answers).split('\n')
    fs.writeFileSync(file, head + kept.map((k, i) => {
      const from = doc.cases[k].nodes[0].line
      return [`= #${i + 1}`, ...all.slice(from, from + doc.cases[k].nodes.length)].join('\n')
    }).join('\n\n') + '\n')
    console.log(`${file}: ${kept.length} 件`)
  } else {
    const named = args.filter(a => a !== '--check')
    for (const file of named.length ? named : fs.readdirSync(DIR).filter(f => f.endsWith('.txt') && f !== 'images.txt').map(f => path.join(DIR, f))) {
      const f = path.basename(file)
      const old = fs.readFileSync(file, 'utf8')
      const doc = parse(old)
      const { answers, vague } = await measure(page, doc.cases)
      if (f === 'differs.txt') {
        const ours = old.split('\n').map(l => l.split('|')[1]?.trim())
        const same = doc.cases.filter((c, k) => c.nodes.every((n, i) => ours[n.line] === answers[k][i]))
        same.forEach(c => { failed = true; console.log(`${f}: 「${c.name}」は Chromium と同じ`) })
        console.log(`${f}: ${doc.cases.length} 件、Chromium と違うもの ${doc.cases.length - same.length}`)
        continue
      }
      vague.forEach(k => { failed = true; console.log(`${f}: 「${doc.cases[k].name}」は丸めの境目に近い`) })
      const next = render(doc, answers)
      if (next === old) console.log(`${f}: ${doc.cases.length} 件、変わりなし`)
      else if (args.includes('--check')) { failed = true; console.log(`${f}: 答えが違う`) }
      else { fs.writeFileSync(file, next); console.log(`${f}: ${doc.cases.length} 件を書き直した`) }
    }
  }
  await browser.close()
  process.exit(failed ? 1 : 0)
}
main().catch(e => { console.error(e); process.exit(2) })
