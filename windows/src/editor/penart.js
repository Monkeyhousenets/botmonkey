// The three pens in the sheet, as inline SVG: a straight port of the phone's markup/PenArt.kt.
// The demo used crops of Samsung's own pen art; we never ship those. These look-alikes keep the
// outline, the band, the cone and above all the TIP in the same place (the live scribble comes out
// of the tip: pen at 50.4% across / 3.4% down, highlighter at 56.7% / 4.2%, as in the demo).
// The pencil and highlighter are drawn in the crops' 120 x 262 units, shown at 34 x 74; the eraser
// is the demo's own 34 x 74 SVG. (SVG rather than canvas because the demo's sheet holds the pens as
// <img> elements in the page; an inline SVG sits in exactly the same spot.)
(function (root) {
  const grad = (id, x1, y1, x2, y2, stops) =>
    `<linearGradient id="${id}" gradientUnits="userSpaceOnUse" x1="${x1}" y1="${y1}" x2="${x2}" y2="${y2}">` +
    stops.map(([o, c]) => `<stop offset="${o}" stop-color="${c}"/>`).join('') + '</linearGradient>';
  // A white barrel, lit from the right, with soft gray edges, as in the crops.
  const barrel = (id, x0, x1) => grad(id, x0, 0, x1, 0, [[0, '#DDE1E5'], [0.22, '#FAFBFC'], [0.45, '#FFFFFF'], [0.78, '#FFFFFF'], [1, '#E6E9EC']]);
  const box = inner => `<svg viewBox="0 0 120 262" width="34" height="74" preserveAspectRatio="none">${inner}</svg>`;

  const PEN = box(
    '<defs>' + barrel('pb', 17, 103) +
    grad('pband', 17, 0, 103, 0, [[0, '#1D44E0'], [0.3, '#2453FF'], [0.75, '#2453FF'], [1, '#1F49E8']]) +
    grad('pwood', 24, 0, 96, 0, [[0, '#D9C6B1'], [0.35, '#E8D7C6'], [0.7, '#E5D4C1'], [1, '#DCCAB6']]) +
    grad('plead', 0, 6, 0, 56, [[0, '#263BA5'], [0.25, '#294CFA'], [1, '#2049EC']]) + '</defs>' +
    // Barrel: x 17..103, shoulders rounding in to the cut wood at y ~140.
    '<path fill="url(#pb)" d="M17 262L17 162C17 150 22 141 28 139L92 139C98 141 103 150 103 162L103 262Z"/>' +
    // Color band, y 165..216.
    '<rect fill="url(#pband)" x="17" y="165" width="86" height="51"/>' +
    // Sharpened wood with the scalloped cut against the barrel.
    '<path fill="url(#pwood)" d="M44 56L76 56L96 134Q84 146 72 135Q60 146 48 135Q36 146 24 134Z"/>' +
    // Lead: the colored point, tip at (60.5, 8.9).
    '<path fill="url(#plead)" d="M58 7Q60.5 5.5 63 7L76 56Q60 59 44 56Z"/>');

  const HIGHLIGHTER = box(
    '<defs>' + barrel('hb', 16, 103) +
    grad('hcone', 16, 0, 103, 0, [[0, '#555557'], [0.5, '#5E5E60'], [1, '#6A6A6C']]) +
    grad('htip', 0, 8, 0, 40, [[0, '#FEFEE7'], [0.25, '#F4EF9A'], [0.8, '#F6EE8A'], [1, '#DBD891']]) + '</defs>' +
    '<rect fill="url(#hb)" x="16" y="214" width="87" height="48"/>' +
    '<rect fill="#E9E488" x="16" y="158" width="87" height="59"/>' +
    // Dark cap: a cone from the collar out to the barrel.
    '<path fill="url(#hcone)" d="M41 62L81 62L103 158L16 158Z"/>' +
    '<rect fill="#515354" x="41" y="40" width="40" height="23"/>' +
    // Chisel tip: cut on a slant from the top right down to the left, tip at (68, 11).
    '<path fill="url(#htip)" d="M67 9L75 8L77 11L77 40L40 40L40 30Z"/>');

  // The demo's own eraser SVG.
  const ERASER = '<svg viewBox="0 0 34 74" width="34" height="74"><rect x="8" y="26" width="18" height="48" rx="3" fill="#f1f3f5" stroke="#d5dade"/><rect x="8" y="26" width="18" height="9" fill="#9aa3ab"/><path d="M8 26V12a5 5 0 015-5h8a5 5 0 015 5v14z" fill="#f4a6a0"/></svg>';

  root.PenArt = { pen: PEN, highlighter: HIGHLIGHTER, eraser: ERASER };
})(typeof self !== 'undefined' ? self : this);
