// Both apps draw the same icons, so read them from the Android folder.
const files = import.meta.glob('../../app/src/main/res/drawable/*.xml', { query: '?raw', import: 'default', eager: true })
const own = import.meta.glob('./icons/*.xml', { query: '?raw', import: 'default', eager: true }) // only on Windows

function toSvg(xml, colored = false) {
  const [width, height] = ['Width', 'Height'].map((side) => xml.match(new RegExp(`viewport${side}="(\\d+)"`))[1])
  const paths = [...xml.matchAll(/<path([^>]*?)\/>/g)].map(([, attributes]) => {
    const get = (name) => attributes.match(new RegExp(`android:${name}="([^"]*)"`))?.[1]
    const color = (name) => (colored ? get(name) : 'currentColor')
    const paint = get('strokeWidth')
      ? `fill="none" stroke="${color('strokeColor')}" stroke-width="${get('strokeWidth')}" stroke-linecap="round" stroke-linejoin="round"`
      : `fill="${color('fillColor')}"`
    return `<path ${paint} d="${get('pathData')}"/>`
  })
  return `<svg viewBox="0 0 ${width} ${height}" aria-hidden="true">${paths.join('')}</svg>`
}

export const icon = (name) => toSvg(own[`./icons/${name}.xml`] ?? files[`../../app/src/main/res/drawable/ic_${name}.xml`])
/** A drawing in its own colors. */
export const art = (name) => toSvg(files[`../../app/src/main/res/drawable/art_${name}.xml`], true)
