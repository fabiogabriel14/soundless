"""Fonte "Maloca" — alfabeto desenhado a partir do logo da Maloca.

Traços do logo: slab pesada e larga, hastes com espora pontuda SEMPRE no meio da altura,
serifa de cima em bloco, serifa de baixo com arco (dois "pés"), bojos em retângulo bem
arredondado com espora só do lado de fora, cantos levemente arredondados.
Unidades: 1000/em, altura das maiúsculas 700.
"""
import math, sys
from shapely.geometry import box, Polygon, Point, LineString, MultiPolygon
from shapely.ops import unary_union
from shapely import affinity
from shapely.geometry.polygon import orient

H = 700          # altura das maiúsculas
MID = H / 2      # a espora fica sempre aqui
S = 128          # haste
OV = 46          # sobra da serifa para cada lado
TS = 104         # altura da serifa de cima
BS = 98          # altura da serifa de baixo
HB = 100         # traço horizontal (barras, braços)
SPD = 46         # profundidade da espora
SPH = 60         # meia altura da espora
ARW = 40         # meia largura do arco da serifa de baixo
ARH = 40         # altura do arco
BR = 16          # raio do "colchete" entre serifa e haste
RND = 7          # arredondamento dos cantos
LSB = 40         # espaço lateral


def rbox(x0, y0, x1, y1, r):
    r = min(r, (x1 - x0) / 2 - 0.01, (y1 - y0) / 2 - 0.01)
    return box(x0 + r, y0 + r, x1 - r, y1 - r).buffer(r, resolution=48)


class G:
    """Uma letra em construção."""

    def __init__(self):
        self.parts, self.spurs, self.cuts, self.late = [], [], [], []

    def add(self, *g): self.parts.extend(g); return self

    def cut(self, *g): self.cuts.extend(g); return self

    # --- peças -------------------------------------------------------------
    def stem(self, x0, y0=0, y1=H, top=True, bot=True, spur="both", arch=True, cup=False, tl=True, tr=True, bl=True, br=True):
        x1 = x0 + S
        self.add(box(x0, y0, x1, y1))
        if top:
            self.add(box(x0 - (OV if tl else 0), y1 - TS, x1 + (OV if tr else 0), y1))
            if cup:
                self.cut(affinity.scale(Point((x0 + x1) / 2, y1 + 6).buffer(1, resolution=32), 34, 28))
        if bot:
            self.add(foot(x0 - (OV if bl else 0), x1 + (OV if br else 0), y0, round_l=bl, round_r=br))
            if arch:
                self.arch((x0 + x1) / 2, y0)
        if spur in ("both", "left"):
            self.spur_v(x0, -1)
        if spur in ("both", "right"):
            self.spur_v(x1, +1)
        return self

    def arch(self, cx, y0=0):
        self.cuts.append(affinity.scale(Point(cx, y0).buffer(1, resolution=48), ARW, ARH))

    def spur_v(self, x, side, y=MID, d=SPD, h=SPH):
        self.spur_edge(lambda yy: x, side, y, d, h)

    def spur_edge(self, xf, side, y=MID, d=SPD, h=SPH):
        """Espora com lados côncavos saindo de uma borda x = xf(y)."""
        pts = []
        n = 24
        for i in range(n + 1):
            t = -1 + 2 * i / n
            yy = y + t * h
            pts.append((xf(yy) + side * d * (1 - abs(t)) ** 1.9, yy))
        for i in range(n, -1, -1):
            t = -1 + 2 * i / n
            yy = y + t * h
            pts.append((xf(yy) - side * 6, yy))
        self.spurs.append(Polygon(pts).buffer(0))

    def spur_line(self, p0, p1, side, y=MID, d=SPD, h=SPH):
        (x0, y0), (x1, y1) = p0, p1
        self.spur_edge(lambda yy: x0 + (x1 - x0) * (yy - y0) / (y1 - y0), side, y, d, h)

    # --- montagem ------------------------------------------------------------
    def build(self):
        g = unary_union(self.parts)
        g = g.buffer(BR, join_style=1).buffer(-BR, join_style=1)      # colchetes
        if self.cuts:
            g = g.difference(unary_union(self.cuts))
        if self.spurs:
            g = unary_union([g] + self.spurs)
        if self.late:
            g = unary_union([g] + self.late)
        g = g.buffer(-RND, join_style=1).buffer(RND, join_style=1)    # cantos macios
        return g


def foot(x0, x1, y0=0, round_l=True, round_r=True):
    """Serifa de baixo com os pés arredondados (o arco do meio é cortado depois)."""
    r = 26
    parts = [box(x0, y0 + r, x1, y0 + BS), box(x0 + r, y0, x1 - r, y0 + BS)]
    parts.append(Point(x0 + r, y0 + r).buffer(r, resolution=32) if round_l else box(x0, y0, x0 + r, y0 + r))
    parts.append(Point(x1 - r, y0 + r).buffer(r, resolution=32) if round_r else box(x1 - r, y0, x1, y0 + r))
    return unary_union(parts)


def ring(x0, y0, x1, y1, ro, t_side, t_tb, ri=None):
    outer = rbox(x0, y0, x1, y1, ro)
    ix0, ix1, iy0, iy1 = x0 + t_side, x1 - t_side, y0 + t_tb, y1 - t_tb
    inner = rbox(ix0, iy0, ix1, iy1, ri if ri is not None else min((ix1 - ix0) / 2, ro))
    return outer.difference(inner)


def diag(p0, p1, w):
    """Traço reto de largura horizontal w entre dois pontos (pontas cortadas na horizontal)."""
    (x0, y0), (x1, y1) = p0, p1
    return Polygon([(x0 - w / 2, y0), (x0 + w / 2, y0), (x1 + w / 2, y1), (x1 - w / 2, y1)])


# =========================== letras ==========================================
L = {}

def letter(ch):
    def deco(f):
        L[ch] = f
        return f
    return deco


@letter("A")
def _A():
    g = G(); W = 640; c = W / 2
    top = 74
    outer = Polygon([(18, BS - 10), (W - 18, BS - 10), (c + top, H), (c - top, H)])
    g.add(outer)
    ap = 560; cb0, cb1 = 210, 300; k = 0.22
    g.cut(Polygon([(c - (ap - cb1) * k, cb1), (c + (ap - cb1) * k, cb1), (c, ap)]))
    g.cut(Polygon([(c - (ap - 0) * k, -5), (c + (ap - 0) * k, -5), (c + (ap - cb0) * k, cb0), (c - (ap - cb0) * k, cb0)]))
    # serifas de baixo
    lx = (18 + c - ap * k) / 2; rx = W - lx
    for cx in (lx, rx):
        g.add(foot(cx - 118, cx + 118)); g.arch(cx)
    g.spur_line((18, BS - 10), (c - top, H), -1)
    g.spur_line((W - 18, BS - 10), (c + top, H), +1)
    return g


@letter("B")
def _B():
    g = G(); x = 50
    g.stem(x, spur="left", tr=False, br=False, arch=False)
    g.add(ring(x, 340, 470, H, 150, 124, HB, ri=70).union(box(x, 340, 300, H)).difference(box(x + S, 340 + HB, 300, H - HB)))
    g.add(ring(x, 0, 520, 380, 165, 128, HB, ri=75).union(box(x, 0, 300, 380)).difference(box(x + S, HB, 300, 380 - HB)))
    g.spur_v(470, +1, y=520, d=SPD * 0.8, h=SPH * 0.8)
    g.spur_v(520, +1, y=190, d=SPD * 0.8, h=SPH * 0.8)
    return g


def o_shape(W, open_right=False):
    g = G()
    g.add(ring(0, 0, W, H, 230, 126, 112, ri=None))
    g.spur_v(0, -1)
    if not open_right:
        g.spur_v(W, +1)
    return g


@letter("O")
def _O():
    return o_shape(510)


@letter("C")
def _C():
    W = 490; g = o_shape(W, open_right=True)
    g.cut(box(W / 2 + 40, 215, W + 60, 485))
    # pontas: pequena barba voltada para a abertura
    g.late.append(Polygon([(W - 92, 485), (W + 2, 485), (W + 2, 440)]))
    g.late.append(Polygon([(W - 92, 215), (W + 2, 215), (W + 2, 260)]))
    return g


@letter("D")
def _D():
    g = G(); x = 50; W = 560
    g.stem(x, spur="left", tr=False, br=False, arch=False)
    g.add(ring(x, 0, W, H, 230, 128, HB, ri=120).union(box(x, 0, 300, H)).difference(box(x + S, HB, 300, H - HB)))
    g.spur_v(W, +1)
    return g


def arm_top(g, x0, x1, beak=True):
    g.add(box(x0, H - HB, x1, H))
    if beak: g.add(box(x1 - 70, H - 200, x1, H))


def arm_bot(g, x0, x1, beak=True):
    g.add(box(x0, 0, x1, HB))
    if beak: g.add(box(x1 - 74, 0, x1, 210))


@letter("E")
def _E():
    g = G(); x = 50
    g.stem(x, spur="left", tr=False, br=False, arch=False)
    arm_top(g, x, 480); arm_bot(g, x, 500)
    g.add(box(x, MID - 48, 400, MID + 48), box(400 - 56, MID - 100, 400, MID + 100))
    return g


@letter("F")
def _F():
    g = G(); x = 50
    g.stem(x, spur="left", tr=False)
    arm_top(g, x, 480)
    g.add(box(x, MID - 48, 400, MID + 48), box(400 - 56, MID - 100, 400, MID + 100))
    return g


@letter("G")
def _G():
    W = 510; g = o_shape(W, open_right=True)
    g.cut(box(W / 2 + 40, 300, W + 60, 485))
    g.late.append(Polygon([(W - 92, 485), (W + 2, 485), (W + 2, 440)]))
    g.add(box(W - 128, 0, W, 330), box(W / 2 - 10, 300 - 90, W + 30, 300))
    return g


@letter("H")
def _H():
    g = G(); a = 50; b = 470
    g.stem(a, spur="left"); g.stem(b, spur="right")
    g.add(box(a + S, MID - 50, b, MID + 50))
    return g


@letter("I")
def _I():
    g = G(); g.stem(50, cup=True); return g


@letter("J")
def _J():
    g = G(); x = 300
    g.stem(x, y0=230, bot=False, spur="both")
    g.add(ring(20, 0, x + S, 470, 190, 128, HB, ri=60).intersection(box(0, 0, 1000, 240)))
    g.add(box(20, 120, 20 + 110, 290))
    return g


@letter("K")
def _K():
    g = G(); x = 50
    g.stem(x, spur="left", tr=False, br=False)
    g.add(diag((x + S - 20, 260), (470, H - TS), 150))
    g.add(box(470 - 75 - OV, H - TS, 470 + 75 + OV - 20, H))
    g.add(diag((x + S + 40, 420), (500, BS), 160))
    g.add(foot(500 - 80 - OV, 500 + 80 + OV - 10)); g.arch(500)
    return g


@letter("L")
def _L():
    g = G(); x = 50
    g.stem(x, cup=True, br=False, arch=False)
    g.add(box(x, 0, 470, HB + 6), box(470 - 86, 0, 470, 250))
    # o braço sobe para a barba numa curva (como no logo)
    r = 90; fx = 470 - 86
    g.late.append(box(fx - r, HB, fx, HB + r).difference(Point(fx - r, HB + r).buffer(r, resolution=48)))
    g.late.append(Point(470 - 43, 250).buffer(43, resolution=32))
    return g


@letter("M")
def _M():
    g = G(); a = 50; b = 600; c = (a + b + S) / 2
    g.stem(a); g.stem(b)
    # V pontudo como no logo: fundo em ~44% da altura, entalhe de cima em ~65%
    g.add(Polygon([(a + S - 10, H), (a + S + 10, H), (c, 476), (b - 10, H), (b + 10, H), (b + 10, 500), (c, 300), (a + S - 10, 500)]))
    g.add(box(a, H - TS, a + S + 90, H), box(b - 90, H - TS, b + S, H))
    return g


@letter("N")
def _N():
    g = G(); a = 50; b = 450
    g.stem(a, y0=0, spur="left"); g.stem(b, y0=0, bot=False, spur="right")
    g.add(Polygon([(a, H), (a + 190, H), (b + S, 0), (b + S - 190, 0)]))
    g.add(box(b + S - 120, 0, b + S, 200))
    return g


@letter("P")
def _P():
    g = G(); x = 50
    g.stem(x, spur="left", tr=False)
    g.add(ring(x, 290, 500, H, 170, 126, HB, ri=70).union(box(x, 290, 300, H)).difference(box(x + S, 290 + HB, 300, H - HB)))
    g.spur_v(500, +1, y=495, d=SPD * 0.8, h=SPH * 0.8)
    return g


@letter("Q")
def _Q():
    g = o_shape(510)
    g.late.append(diag((300, 120), (430, -110), 120).union(box(330, -150, 540, -70)))
    return g


@letter("R")
def _R():
    g = G(); x = 50
    g.stem(x, spur="left", tr=False, br=False)
    g.add(ring(x, 290, 500, H, 170, 126, HB, ri=70).union(box(x, 290, 300, H)).difference(box(x + S, 290 + HB, 300, H - HB)))
    g.add(diag((330, 330), (480, BS), 150))
    g.add(foot(480 - 75 - OV, 480 + 75 + OV)); g.arch(480)
    return g


@letter("S")
def _S():
    g = G(); W = 480; m0 = 300; m1 = m0 + HB
    top = ring(0, m0, W - 20, H, 170, 124, HB, ri=70).difference(box(W / 2, m1, W + 50, H - HB - 40)).difference(box(W / 2, m0 - 5, W + 50, m1 + 5))
    bot = ring(0, 0, W, m1, 180, 126, HB, ri=70).difference(box(-50, HB + 40, W / 2, m0)).difference(box(-50, m0 - 5, W / 2, m1 + 5))
    g.add(top, bot, box(W / 2 - 40, m0, W / 2 + 40, m1))
    g.add(box(W - 20 - 80, H - 230, W - 20, H - HB + 5))   # barba de cima
    g.add(box(0, HB - 5, 82, 230))                          # barba de baixo
    return g


@letter("T")
def _T():
    g = G(); W = 600; x = W / 2 - S / 2
    g.add(box(0, H - HB, W, H), box(0, H - 220, 80, H), box(W - 80, H - 220, W, H))
    g.stem(x, top=False)
    return g


@letter("U")
def _U():
    g = G(); a = 40; b = 440
    g.stem(a, y0=200, bot=False, spur="left"); g.stem(b, y0=200, bot=False, spur="right")
    g.add(ring(a, 0, b + S, 460, 220, 128, HB, ri=None).intersection(box(0, 0, 1000, 260)))
    return g


@letter("V")
def _V():
    g = G(); W = 620; c = W / 2
    g.add(Polygon([(0, H), (230, H), (c + 60, 0), (c - 60, 0)]), Polygon([(W, H), (W - 230, H), (c - 60, 0), (c + 60, 0)]))
    g.cut(Polygon([(230, H + 5), (W - 230, H + 5), (c, 210)]))
    g.add(box(-OV + 30, H - TS, 230 + OV - 20, H), box(W - 230 - OV + 20, H - TS, W + OV - 30, H))
    g.spur_line((0, H), (c - 60, 0), -1)
    g.spur_line((W, H), (c + 60, 0), +1)
    return g


@letter("W")
def _W():
    g = G(); W = 880
    def v(x0, x1, top_l, top_r):
        c = (x0 + x1) / 2
        g.add(Polygon([(x0, H), (x0 + 170, H), (c + 50, 0), (c - 50, 0)]), Polygon([(x1, H), (x1 - 170, H), (c - 50, 0), (c + 50, 0)]))
    v(0, 500, 1, 1); v(380, W, 1, 1)
    g.cut(Polygon([(170, H + 5), (330, H + 5), (250, 220)]), Polygon([(W - 330, H + 5), (W - 170, H + 5), (W - 250, 220)]))
    g.add(box(-OV + 30, H - TS, 170 + OV - 10, H), box(W - 170 - OV + 10, H - TS, W + OV - 30, H))
    g.spur_line((0, H), (200, 0), -1)
    g.spur_line((W, H), (W - 200, 0), +1)
    return g


@letter("X")
def _X():
    g = G(); W = 620
    g.add(Polygon([(40, H - TS), (220, H - TS), (W - 40, BS), (W - 220, BS)]))
    g.add(Polygon([(W - 40, H - TS), (W - 220, H - TS), (40, BS), (220, BS)]))
    for cx in (130, W - 130):
        g.add(box(cx - 90 - OV, H - TS, cx + 90 + OV, H))
        g.add(foot(cx - 90 - OV, cx + 90 + OV)); g.arch(cx)
    return g


@letter("Y")
def _Y():
    g = G(); W = 620; x = W / 2 - S / 2
    g.add(Polygon([(30, H - TS), (220, H - TS), (x + S, 300), (x, 300)]))
    g.add(Polygon([(W - 30, H - TS), (W - 220, H - TS), (x, 300), (x + S, 300)]))
    for cx in (125, W - 125):
        g.add(box(cx - 95 - OV, H - TS, cx + 95 + OV, H))
    g.stem(x, y0=0, y1=330, top=False, spur="none")
    return g


@letter("Z")
def _Z():
    g = G(); W = 520
    g.add(box(0, H - HB, W, H), box(0, H - 220, 80, H))
    g.add(box(0, 0, W, HB), box(W - 80, 0, W, 220))
    g.add(Polygon([(W - 200, H - HB + 1), (W, H - HB + 1), (200, HB - 1), (0, HB - 1)]))
    return g


# ============================ números =========================================
@letter("0")
def _0():
    return o_shape(450)


@letter("1")
def _1():
    g = G(); x = 160
    g.stem(x, top=False, spur="both")
    g.add(Polygon([(x, H), (x + S, H), (x + S, H - 120), (0, H - 210), (0, H - 120)]))
    return g


@letter("2")
def _2():
    g = G(); W = 480
    g.add(ring(0, 260, W, H, 200, 124, HB, ri=70).difference(box(-50, 260, W / 2, H - HB - 40)).difference(box(-50, 0, W + 50, 380)))
    g.add(box(0, H - 260, 84, H - HB))
    g.add(Polygon([(W - 124, 430), (W, 430), (130, HB - 1), (0, HB - 1)]))
    g.add(box(0, 0, W, HB), box(W - 80, 0, W, 200))
    return g


@letter("3")
def _3():
    g = G(); W = 480; m0 = 300; m1 = m0 + HB
    top = ring(20, m0, W - 20, H, 170, 124, HB, ri=70).difference(box(-50, m1, W / 2, H - HB - 40))
    bot = ring(0, 0, W, m1, 180, 126, HB, ri=70).difference(box(-50, HB + 40, W / 2, m0)).difference(box(W / 2, m0 - 5, W + 50, m1 + 5))
    g.add(top, bot, box(20, H - 230, 100, H - HB + 5), box(0, HB - 5, 82, 230))
    g.cut(box(-50, m0, 130, m1))
    return g


@letter("4")
def _4():
    g = G(); W = 520; x = W - 150 - S
    g.stem(x, top=False, spur="none")
    g.add(box(x, 300, x + S, H), Polygon([(x, H), (x + S, H), (130, 300), (0, 300)]))
    g.add(box(0, 200, W, 300))
    return g


@letter("5")
def _5():
    g = G(); W = 480
    g.add(box(10, H - HB, W - 10, H), box(W - 90, H - 210, W - 10, H))
    g.add(box(10, 330, 10 + S, H))
    bot = ring(0, 0, W, 470, 190, 126, HB, ri=70).difference(box(-50, HB + 40, W / 2, 470 - HB))
    g.add(bot, box(0, HB - 5, 82, 230))
    return g


@letter("6")
def _6():
    g = G(); W = 480
    g.add(ring(0, 0, W, 450, 190, 126, HB, ri=70))
    g.add(ring(0, 0, W, H, 230, 126, HB, ri=90).difference(box(W / 2, 200, W + 50, H - HB - 60)).difference(box(-50, -10, W + 50, 300)))
    g.add(box(W - 90, H - 230, W, H - HB + 5))
    g.add(box(0, 200, S, 560))
    return g


@letter("7")
def _7():
    g = G(); W = 500
    g.add(box(0, H - HB, W, H), box(0, H - 220, 80, H))
    g.add(Polygon([(W - 160, H - HB + 1), (W, H - HB + 1), (260, BS), (120, BS)]))
    g.add(foot(190 - 100 - OV / 2, 190 + 100 + OV / 2)); g.arch(190)
    return g


@letter("8")
def _8():
    g = G(); W = 480
    g.add(ring(30, 310, W - 30, H, 160, 120, HB, ri=60), ring(0, 0, W, 410, 180, 126, HB, ri=70))
    g.spur_v(0, -1, y=205, d=SPD * 0.7, h=SPH * 0.7); g.spur_v(W, +1, y=205, d=SPD * 0.7, h=SPH * 0.7)
    return g


@letter("9")
def _9():
    g = _6()
    shp = g.build()
    return ("prebuilt", affinity.rotate(shp, 180, origin=(240, H / 2)))


# ============================ pontuação =======================================
def dot(x, y, s=150):
    return rbox(x, y, x + s, y + s, 30)


@letter(".")
def _p():
    g = G(); g.add(dot(0, 0)); return g


@letter(",")
def _comma():
    g = G(); g.add(dot(0, 0), Polygon([(40, 10), (150, 10), (60, -150), (0, -150)])); return g


@letter(":")
def _colon():
    g = G(); g.add(dot(0, 0), dot(0, 380)); return g


@letter(";")
def _semi():
    g = G(); g.add(dot(0, 380), dot(0, 0), Polygon([(40, 10), (150, 10), (60, -150), (0, -150)])); return g


@letter("!")
def _excl():
    g = G(); g.add(Polygon([(0, H), (160, H), (115, 220), (45, 220)]), dot(5, 0)); return g


@letter("?")
def _q():
    g = G(); W = 460
    g.add(ring(0, 300, W, H, 180, 124, HB, ri=60).difference(box(-50, 280, W / 2 - 40, H - HB - 40)).difference(box(-50, 280, W + 50, 380)))
    g.add(box(0, H - 240, 84, H - HB))
    g.add(box(W / 2 - 70, 210, W / 2 + 64, 400))
    g.add(dot(W / 2 - 78, 0))
    return g


@letter("-")
def _hy():
    g = G(); g.add(box(0, 260, 300, 360)); return g


@letter("'")
def _ap():
    g = G(); g.add(Polygon([(0, H), (130, H), (90, 450), (40, 450)])); return g


@letter('"')
def _qq():
    g = G(); g.add(Polygon([(0, H), (130, H), (90, 450), (40, 450)]), Polygon([(180, H), (310, H), (270, 450), (220, 450)])); return g


@letter("(")
def _lp():
    g = G(); g.add(ring(0, -120, 520, H + 60, 260, 120, 120).intersection(box(-10, -130, 200, H + 70))); return g


@letter(")")
def _rp():
    g = G(); g.add(ring(-320, -120, 200, H + 60, 260, 120, 120).intersection(box(0, -130, 210, H + 70))); return g


@letter("/")
def _sl():
    g = G(); g.add(Polygon([(260, H), (400, H), (140, -60), (0, -60)])); return g


@letter("%")
def _pc():
    g = G()
    g.add(ring(0, 400, 230, H, 100, 80, 80), ring(390, 0, 620, 300, 100, 80, 80))
    g.add(Polygon([(420, H), (540, H), (200, 0), (80, 0)]))
    return g


@letter("+")
def _plus():
    g = G(); g.add(box(0, 260, 380, 360), box(140, 120, 240, 500)); return g


@letter("&")
def _amp():
    return L["E"]()


# ============================ acentos =========================================
def acc_acute(cx):
    return Polygon([(cx - 40, 760), (cx + 50, 760), (cx + 150, 900), (cx + 30, 900)])


def acc_grave(cx):
    return affinity.scale(acc_acute(cx), -1, 1, origin=(cx, 0))


def acc_circ(cx):
    return Polygon([(cx - 170, 760), (cx - 60, 760), (cx, 830), (cx + 60, 760), (cx + 170, 760), (cx + 55, 900), (cx - 55, 900)])


def acc_tilde(cx):
    pts = [(cx - 170 + i * 340 / 40, 800 + 40 * math.sin(i / 40 * 2 * math.pi + 0.3)) for i in range(41)]
    return LineString(pts).buffer(38, cap_style=2)


def acc_diaer(cx):
    return unary_union([rbox(cx - 170, 770, cx - 40, 900, 25), rbox(cx + 40, 770, cx + 170, 900, 25)])


def acc_ced(cx):
    return Polygon([(cx - 20, 0), (cx + 70, 0), (cx + 120, -90), (cx + 20, -190), (cx - 80, -190), (cx - 20, -110)])


ACCENTED = {
    "Á": ("A", acc_acute), "À": ("A", acc_grave), "Â": ("A", acc_circ), "Ã": ("A", acc_tilde), "Ä": ("A", acc_diaer),
    "É": ("E", acc_acute), "È": ("E", acc_grave), "Ê": ("E", acc_circ), "Ë": ("E", acc_diaer),
    "Í": ("I", acc_acute), "Ì": ("I", acc_grave), "Î": ("I", acc_circ), "Ï": ("I", acc_diaer),
    "Ó": ("O", acc_acute), "Ò": ("O", acc_grave), "Ô": ("O", acc_circ), "Õ": ("O", acc_tilde), "Ö": ("O", acc_diaer),
    "Ú": ("U", acc_acute), "Ù": ("U", acc_grave), "Û": ("U", acc_circ), "Ü": ("U", acc_diaer),
    "Ñ": ("N", acc_tilde), "Ç": ("C", acc_ced),
}


def shape_of(ch):
    r = L[ch]()
    if isinstance(r, tuple):
        return r[1]
    return r.build()


def normalize(shp):
    minx, miny, maxx, maxy = shp.bounds
    shp = affinity.translate(shp, LSB - minx, 0)
    return shp, int(round(maxx - minx + 2 * LSB))


def all_glyphs():
    out = {}
    for ch in L:
        shp, adv = normalize(shape_of(ch))
        out[ch] = (shp, adv)
    for ch, (base, f) in ACCENTED.items():
        shp, adv = out[base]
        minx, _, maxx, _ = shp.bounds
        cx = (minx + maxx) / 2
        acc = f(cx)
        if ch == "Ç":
            acc = acc
        out[ch] = (unary_union([shp, acc]), adv)
    return out


if __name__ == "__main__":
    import pickle
    gl = all_glyphs()
    pickle.dump(gl, open("/tmp/mf/glyphs.pkl", "wb"))
    print(len(gl), "glifos")
