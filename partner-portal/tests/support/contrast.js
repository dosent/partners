// Resolve actual stacked backgrounds, including alpha; fail on unsupported images.
export async function contrastSamples(locator) {
  return locator.evaluateAll(elements => elements.map(el => {
    const rgba = value => {
      const numbers = value.match(/[\d.]+/g)?.map(Number);
      if (!value.startsWith('rgb') || !numbers || numbers.length < 3) throw new Error(`Unsupported color ${value}`);
      return [...numbers.slice(0, 3), numbers[3] ?? 1];
    };
    const over = (fg, bg) => {
      const alpha = fg[3] + bg[3] * (1 - fg[3]);
      if (alpha === 0) return [0, 0, 0, 0];
      return [...fg.slice(0, 3).map((v, i) => (v * fg[3] + bg[i] * bg[3] * (1 - fg[3])) / alpha), alpha];
    };
    let bg = [0, 0, 0, 0];
    for (let node = el; node; node = node.parentElement) {
      const style = getComputedStyle(node);
      if (Number(style.opacity) !== 1) throw new Error('Opacity requires pixel audit');
      if (bg[3] < 1 && style.backgroundImage !== 'none') throw new Error(`Background image requires pixel audit: ${style.backgroundImage}`);
      bg = over(bg, rgba(style.backgroundColor));
      if (bg[3] === 1) break;
    }
    if (bg[3] !== 1) throw new Error('No opaque background: pixel audit required');
    const style = getComputedStyle(el);
    const fg = over(rgba(style.color), bg);
    const luminance = color => color.slice(0, 3).map(v => v / 255).map(v => v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4).reduce((sum, v, i) => sum + v * [.2126, .7152, .0722][i], 0);
    const [light, dark] = [luminance(fg), luminance(bg)].sort((a, b) => b - a);
    const large = parseFloat(style.fontSize) >= 24 || (parseFloat(style.fontSize) >= 18.66 && Number(style.fontWeight) >= 700);
    return { text: el.textContent.trim().slice(0, 60), ratio: (light + .05) / (dark + .05), minimum: large ? 3 : 4.5 };
  }));
}
