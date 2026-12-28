// Both apps draw the same icons, so read them from the Android folder.
const files = import.meta.glob('../../app/src/main/res/drawable/ic_*.xml', { query: '?raw', import: 'default', eager: true })
const own = import.meta.glob('./icons/*.xml', { query: '?raw', import: 'default', eager: true }) // only on Windows

function toSvg(xml) {
  const size = xml.match(/viewportWidth="(\d+)"/)[1]
  const paths = [...xml.matchAll(/<path([^>]*?)\/>/g)].map(([, attributes]) => {
    const get = (name) => attributes.match(new RegExp(`android:${name}="([^"]*)"`))?.[1]
    const paint = get('strokeWidth')
      ? `fill="none" stroke="currentColor" stroke-width="${get('strokeWidth')}" stroke-linecap="round" stroke-linejoin="round"`
      : 'fill="currentColor"'
    return `<path ${paint} d="${get('pathData')}"/>`
  })
  return `<svg viewBox="0 0 ${size} ${size}" aria-hidden="true">${paths.join('')}</svg>`
}

export const icon = (name) => toSvg(own[`./icons/${name}.xml`] ?? files[`../../app/src/main/res/drawable/ic_${name}.xml`])
