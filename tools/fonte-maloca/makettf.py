import pickle
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen
from shapely.geometry import MultiPolygon, Polygon
from shapely.geometry.polygon import orient

gl = pickle.load(open("/tmp/mf/glyphs.pkl", "rb"))
NAMES = {".": "period", ",": "comma", ":": "colon", ";": "semicolon", "!": "exclam", "?": "question", "-": "hyphen",
         "'": "quotesingle", '"': "quotedbl", "(": "parenleft", ")": "parenright", "/": "slash", "%": "percent",
         "+": "plus", "&": "ampersand"}


def gname(ch):
    if ch in NAMES: return NAMES[ch]
    if ch.isdigit(): return "d" + ch
    if ch.isascii(): return ch
    return "uni%04X" % ord(ch)


def draw(shp):
    pen = TTGlyphPen(None)
    polys = shp.geoms if isinstance(shp, MultiPolygon) else [shp]
    for p in polys:
        p = orient(p.simplify(0.8, preserve_topology=True), sign=-1.0)   # externo horário (TrueType)
        rings = [p.exterior] + list(p.interiors)
        for r in rings:
            pts = [(round(x), round(y)) for x, y in list(r.coords)[:-1]]
            clean = []
            for q in pts:
                if not clean or clean[-1] != q: clean.append(q)
            if len(clean) < 3: continue
            pen.moveTo(clean[0])
            for q in clean[1:]: pen.lineTo(q)
            pen.closePath()
    return pen.glyph()


order = [".notdef", "space"]
glyphs, metrics, cmap = {}, {}, {}
nd = TTGlyphPen(None); nd.moveTo((50, 0)); nd.lineTo((50, 700)); nd.lineTo((450, 700)); nd.lineTo((450, 0)); nd.closePath()
glyphs[".notdef"] = nd.glyph(); metrics[".notdef"] = (500, 50)
glyphs["space"] = TTGlyphPen(None).glyph(); metrics["space"] = (260, 0)
cmap[32] = "space"; cmap[0xA0] = "space"
for ch, (shp, adv) in gl.items():
    n = gname(ch)
    order.append(n)
    glyphs[n] = draw(shp)
    metrics[n] = (adv, int(shp.bounds[0]))
    cmap[ord(ch)] = n
    low = ch.lower()
    if low != ch and len(low) == 1:
        cmap[ord(low)] = n                      # só maiúsculas, como no logo

fb = FontBuilder(1000, isTTF=True)
fb.setupGlyphOrder(order)
fb.setupCharacterMap(cmap)
fb.setupGlyf(glyphs)
fb.setupHorizontalMetrics(metrics)
fb.setupHorizontalHeader(ascent=950, descent=-250)
fb.setupNameTable({"familyName": "Maloca", "styleName": "Regular", "uniqueFontIdentifier": "Maloca-Regular-1.0",
                   "fullName": "Maloca Regular", "psName": "Maloca-Regular", "version": "Version 1.0",
                   "copyright": "Fonte desenhada a partir do logo da Maloca, para o app Soundless."})
fb.setupOS2(sTypoAscender=950, sTypoDescender=-250, sTypoLineGap=0, usWinAscent=1000, usWinDescent=300,
            sCapHeight=700, sxHeight=700, fsType=0)
fb.setupPost()
fb.save("/tmp/mf/Maloca-Regular.ttf")
print("ok", len(order), "glifos")
