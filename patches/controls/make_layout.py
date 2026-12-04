#!/usr/bin/env python3
"""
Generates NovaLauncher's phone control layout (nova_phone.json) in ZalithLauncher2's
LayerController format (editorVersion 12), and checks it the way upstream's
data classes do (ranges, required keys, unique ids, layer references), plus a
no-overlap / safe-area / spacing checks at 20:9 and 2.4:1 (overlap also at 16:9).

Design (all original; labels are plain text / standard Unicode arrows, no game art):
  - Frosted look: dark translucent fill, thin light border, fully rounded pills/circles.
    animateSwap is off on every style, so a press only swaps colours: no animation work.
  - Left thumb: a real analog joystick (upstream JoystickData) with a small 0.2 dead zone;
    push past the rim to lock forward = sprint (Ctrl), like upstream's default.
  - Right thumb: JUMP (largest, bottom-right corner), SNEAK (toggle) next to it, HIT and
    USE above (both "penetrable", so a held attack/use still lets the finger turn the
    camera), INV within thumb reach, plus DROP and SWAP.
  - Top row, right-aligned and below the status bar / camera cutout: small system pills
    (ESC, CHAT, VIEW = F5, LIST = Tab, F3, keyboard) and, right-most, HUD, which toggles the
    other layers off/on (e.g. to read F3 or take a screenshot). The left of the top edge
    stays clear for Minecraft's F3 debug text.
  - Nothing sits in a landscape side cutout (SIDE_SAFE), and thumb buttons keep a clear
    gap (MIN_GAP) from each other; HIT is set well apart from INV and JUMP.
Every key fires on touch-down through upstream's own input path.

Run:  python3 make_layout.py  -> writes nova_phone.json next to this script.
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "nova_phone.json")


def argb(a, r, g, b):
    return (a << 24) | (r << 16) | (g << 8) | b


# Palette (matches the launcher UI)
FROST = argb(0x66, 0x07, 0x1A, 0x1E)        # dark translucent fill
FROST_PRESSED = argb(0xD9, 0xF7, 0xF7, 0xF5)  # near-white when held
WHITE = argb(0xFF, 0xFF, 0xFF, 0xFF)
INK = argb(0xFF, 0x07, 0x14, 0x1A)
EDGE = argb(0x40, 0xFF, 0xFF, 0xFF)          # thin light border
GLOW = argb(0xFF, 0xB4, 0xC8, 0xFF)          # periwinkle accent (launcher primary)
GLOW_SOFT = argb(0x59, 0xB4, 0xC8, 0xFF)
ORANGE = argb(0xFF, 0xA6, 0x6B, 0xFF)        # purple: joystick locked (sprint)
SYS_FILL = argb(0x47, 0x07, 0x1A, 0x1E)


def shape(r):
    return {"topStart": float(r), "topEnd": float(r), "bottomEnd": float(r), "bottomStart": float(r)}


def style_cfg(bg, bg_p, fg, fg_p, border, border_p, bw=2, bw_p=2, radius=100.0, font=None, alpha=1.0):
    cfg = {
        "alpha": alpha, "pressedAlpha": 1.0,
        "backgroundColor": bg, "pressedBackgroundColor": bg_p,
        "contentColor": fg, "pressedContentColor": fg_p,
        "borderWidth": bw, "pressedBorderWidth": bw_p,
        "borderColor": border, "pressedBorderColor": border_p,
        "borderRadius": shape(radius), "pressedBorderRadius": shape(radius),
    }
    if font is not None:
        cfg["fontSize"] = font
        cfg["pressedFontSize"] = font
    return cfg


def style(name, uuid, cfg):
    return {"name": name, "uuid": uuid, "animateSwap": False, "commonStyle": True,
            "lightStyle": cfg, "darkStyle": cfg}


STYLES = [
    style("Nova Frost", "a1f0n0va0001", style_cfg(FROST, FROST_PRESSED, WHITE, INK, EDGE, WHITE, font=15)),
    style("Nova Frost Large", "a1f0n0va0002", style_cfg(FROST, FROST_PRESSED, WHITE, INK, EDGE, WHITE, font=20)),
    style("Nova Accent", "a1f0n0va0003", style_cfg(FROST, GLOW, GLOW, INK, GLOW_SOFT, GLOW, font=22)),
    style("Nova System", "a1f0n0va0004", style_cfg(SYS_FILL, FROST_PRESSED, WHITE, INK, EDGE, WHITE, bw=1, bw_p=1, font=11)),
]
S_FROST, S_LARGE, S_ACCENT, S_SYS = (s["uuid"] for s in STYLES)

JOYSTICK_STYLES = [{
    "name": "Nova Frost Stick", "uuid": "a1f0n0va0010", "commonStyle": True,
    "lightStyle": None, "darkStyle": None,
}]
_stick = {
    "alpha": 1.0,
    "backgroundColor": argb(0x52, 0x07, 0x1A, 0x1E),
    "joystickColor": argb(0xD9, 0xF7, 0xF7, 0xF5),
    "joystickCanLockColor": GLOW,
    "joystickLockedColor": ORANGE,
    "lockMarkColor": WHITE,
    "borderWidthRatio": 3,
    "borderColor": EDGE,
    "backgroundShape": 50,
    "joystickShape": 50,
    "joystickSize": 0.42,
}
JOYSTICK_STYLES[0]["lightStyle"] = dict(_stick)
JOYSTICK_STYLES[0]["darkStyle"] = dict(_stick)

# Reference phone: 20:9 landscape. Sizes are % of screen height (upstream "percentage", x100).
REF_ASPECT = 20 / 9


def to_pos(left_frac_h, top_frac_h, w_frac_h, h_frac_h, aspect=REF_ASPECT):
    """Place a widget whose top-left is at (left, top) in units of screen height.
    Upstream maps position 0..10000 onto (screen - widget) along each axis."""
    W, H = aspect, 1.0
    x = 0 if W - w_frac_h <= 0 else round(left_frac_h / (W - w_frac_h) * 10000)
    y = 0 if H - h_frac_h <= 0 else round(top_frac_h / (H - h_frac_h) * 10000)
    return {"x": max(0, min(10000, x)), "y": max(0, min(10000, y))}


def anchored(right=None, left=None, top=None, bottom=None, w=0.1, h=0.1, aspect=REF_ASPECT):
    W = aspect
    lx = left if left is not None else W - right - w
    ty = top if top is not None else 1.0 - bottom - h
    return to_pos(lx, ty, w, h, aspect)


def text(default, zh=None):
    q = []
    if zh:
        q = [{"language_tag": "zh", "value": zh}, {"language_tag": "zh-CN", "value": zh}]
    return {"default": default, "matchQueue": q}


def size(w, h):
    return {"type": "percentage", "widthDp": 50.0, "heightDp": 50.0,
            "widthPercentage": round(w * 10000), "heightPercentage": round(h * 10000),
            "widthReference": "screen_height", "heightReference": "screen_height"}


def key(k):
    return {"type": "key", "key": k}


def launcher(k):
    return {"type": "launcher_event", "key": k}


def button(uuid, label, pos, w, h, style_id, events, *, zh=None, penetrable=False, toggle=False,
           swipe=False, vis="always", bold=True):
    return {
        "text": text(label, zh), "uuid": uuid, "position": pos, "buttonSize": size(w, h),
        "buttonStyle": style_id, "textAlignment": "Center", "textBold": bold, "textItalic": False,
        "textUnderline": False, "visibilityType": vis, "clickEvents": events,
        "isSwipple": swipe, "isPenetrable": penetrable, "isToggleable": toggle,
        # geometry kept for the overlap check only (stripped before writing)
        "_geom": (w, h),
    }


# ---- layer ids ----
L_SYS, L_HUD, L_ACT, L_MOVE = "n0va1ay3r5y5", "n0va1ay3rhud", "n0va1ay3rac7", "n0va1ay3rm0v"


# Safe areas (fractions of screen height, measured on a 20:9 phone ~393 dp tall in landscape):
#  - TOP_SAFE: the status bar / notification shade strip and a top punch-hole camera (~32 dp);
#    the top row starts below it.
#  - SIDE_SAFE: a punch-hole / notch on a short edge in landscape (~24 dp); nothing sits in it.
#  - F3_CLEAR: the left part of the screen kept free at the top, where Minecraft's F3 debug
#    text is drawn, so the top row starts on the right half.
TOP_SAFE = 0.10
SIDE_SAFE = 0.065
F3_CLEAR = 0.45      # fraction of screen WIDTH left empty at the top (checked at every aspect)
MIN_GAP = 0.08       # minimum clear gap between thumb buttons (fraction of height, ~31 dp)


def build(aspect=REF_ASPECT):
    m = 0.035          # bottom margin (fraction of height)
    sys_w, sys_h, sys_gap = 0.12, 0.085, 0.045
    sys_defs = [
        ("n0va0b7n0001", "ESC", [key("GLFW_KEY_ESCAPE")], None),
        ("n0va0b7n0002", "CHAT", [key("GLFW_KEY_T")], "聊天"),
        ("n0va0b7n0003", "VIEW", [key("GLFW_KEY_F5")], "视角"),
        ("n0va0b7n0004", "LIST", [key("GLFW_KEY_TAB")], "列表"),
        ("n0va0b7n0005", "F3", [key("GLFW_KEY_F3")], None),
        ("n0va0b7n0006", "\u2328\ufe0e", [launcher("launcher.event.switch_ime")], None),
    ]
    # Top row, right-aligned below the status bar: [ESC CHAT VIEW LIST F3 KBD]  [HUD]
    # (HUD is the right-most pill; the left of the screen stays clear for the F3 text.)
    hud_right = SIDE_SAFE
    sys_buttons = []
    n = len(sys_defs)
    for i, (uid, label, ev, zh) in enumerate(sys_defs):
        right = hud_right + (sys_w + sys_gap * 1.6) + (n - 1 - i) * (sys_w + sys_gap)
        pos = anchored(right=right, top=TOP_SAFE, w=sys_w, h=sys_h, aspect=aspect)
        sys_buttons.append(button(uid, label, pos, sys_w, sys_h, S_SYS, ev, zh=zh))

    # HUD hides/shows the action, move and system layers (e.g. to read F3 or take a screenshot);
    # the HUD pill itself stays on its own layer.
    hud = button("n0va0b7n0010", "HUD", anchored(right=hud_right, top=TOP_SAFE, w=sys_w, h=sys_h, aspect=aspect),
                 sys_w, sys_h, S_SYS, [{"type": "switch_layer", "key": L_ACT}, {"type": "switch_layer", "key": L_MOVE},
                                       {"type": "switch_layer", "key": L_SYS}])

    # Right thumb cluster (circles), laid out in (right, bottom) offsets. JUMP anchors the corner;
    # HIT sits up and to the left of JUMP with a wide gap, INV is above JUMP at the right edge,
    # so HIT never shares an edge with either.
    jump_d, sneak_d, hit_d, use_d, inv_d, small_d = 0.215, 0.165, 0.175, 0.165, 0.15, 0.12
    r0 = SIDE_SAFE
    jump = (r0, 0.06)
    sneak = (r0 + jump_d + 0.09, m)
    hit = (r0 + 0.14, 0.375)
    use = (hit[0] + hit_d + 0.10, 0.30)
    inv = (r0, 0.615)
    drop = (r0 + inv_d + 0.085, 0.64)
    swap = (drop[0] + small_d + 0.085, 0.64)

    def at(rb, d):
        return anchored(right=rb[0], bottom=rb[1], w=d, h=d, aspect=aspect)

    act = [
        button("n0va0b7n0020", "\u2191", at(jump, jump_d), jump_d, jump_d, S_ACCENT, [key("GLFW_KEY_SPACE")], swipe=True),
        button("n0va0b7n0021", "\u2193", at(sneak, sneak_d), sneak_d, sneak_d, S_LARGE, [key("GLFW_KEY_LEFT_SHIFT")], toggle=True),
        button("n0va0b7n0022", "HIT", at(hit, hit_d), hit_d, hit_d, S_FROST, [launcher("GLFW_MOUSE_BUTTON_LEFT")],
               zh="攻击", penetrable=True),
        button("n0va0b7n0023", "USE", at(use, use_d), use_d, use_d, S_FROST, [launcher("GLFW_MOUSE_BUTTON_RIGHT")],
               zh="使用", penetrable=True),
        button("n0va0b7n0024", "INV", at(inv, inv_d), inv_d, inv_d, S_FROST, [key("GLFW_KEY_E")], zh="背包"),
        button("n0va0b7n0025", "DROP", at(drop, small_d), small_d, small_d, S_SYS, [key("GLFW_KEY_Q")], zh="丢弃"),
        button("n0va0b7n0026", "\u21c4", at(swap, small_d), small_d, small_d, S_SYS, [key("GLFW_KEY_F")]),
    ]

    stick = 0.40
    move_stick = {
        "uuid": "n0va0j0y0001",
        "position": anchored(left=SIDE_SAFE + 0.01, bottom=m * 1.4, w=stick, h=stick, aspect=aspect),
        "sizeType": "percentage", "sizeDp": 200.0, "sizePercentage": round(stick * 10000),
        "visibilityType": "in_game", "joystickStyleId": "a1f0n0va0010",
        "deadZoneRatio": 0.2, "lockThreshold": 0.35, "canLock": True, "triggerMode": "drag",
        "directionEvents": {
            "north": [key("GLFW_KEY_W")], "north_east": [key("GLFW_KEY_W"), key("GLFW_KEY_D")],
            "north_west": [key("GLFW_KEY_W"), key("GLFW_KEY_A")], "south": [key("GLFW_KEY_S")],
            "south_east": [key("GLFW_KEY_S"), key("GLFW_KEY_D")], "south_west": [key("GLFW_KEY_S"), key("GLFW_KEY_A")],
            "east": [key("GLFW_KEY_D")], "west": [key("GLFW_KEY_A")],
        },
        "lockEvents": [key("GLFW_KEY_LEFT_CONTROL")],
        "_geom": (stick, stick),
    }

    layers = [
        {"name": "Nova system", "uuid": L_SYS, "hide": False, "hideWhenMouse": True, "hideWhenGamepad": True,
         "visibilityType": "always", "normalButtons": sys_buttons},
        {"name": "Nova HUD toggle", "uuid": L_HUD, "hide": False, "hideWhenMouse": True, "hideWhenGamepad": True,
         "visibilityType": "in_game", "normalButtons": [hud]},
        {"name": "Nova actions", "uuid": L_ACT, "hide": False, "hideWhenMouse": True, "hideWhenGamepad": True,
         "visibilityType": "in_game", "normalButtons": act},
        {"name": "Nova move", "uuid": L_MOVE, "hide": False, "hideWhenMouse": True, "hideWhenGamepad": True,
         "visibilityType": "in_game", "joystickButtons": [move_stick]},
    ]
    return {
        "info": {
            "name": text("Nova Phone"),
            "author": text("NovaLauncher"),
            "description": text("Phone layout v2: analog stick, thumb-reach jump/sneak/inventory, top row below "
                                "the status bar and clear of the F3 text. "
                                "Original NovaLauncher layout for ZalithLauncher2's control editor."),
            "versionCode": 2, "versionName": "2.0",
        },
        "layers": layers,
        "styles": STYLES,
        "joystickStyles": JOYSTICK_STYLES,
        "editorVersion": 12,
    }


# ---------------------------------------------------------------------------
# Checks (mirror upstream's init { checkInRange(...) } plus references and overlaps)
# ---------------------------------------------------------------------------
def check(layout, aspect, strict=True):
    errs = []
    style_ids = {s["uuid"] for s in layout["styles"]}
    stick_ids = {s["uuid"] for s in layout["joystickStyles"]}
    layer_ids = {l["uuid"] for l in layout["layers"]}
    uuids = []
    for s in layout["styles"]:
        for cfg in (s["lightStyle"], s["darkStyle"]):
            for k in ("alpha", "pressedAlpha"):
                if not 0 <= cfg[k] <= 1: errs.append(f"{s['name']}: {k}")
            for k in ("borderWidth", "pressedBorderWidth"):
                if not 0 <= cfg[k] <= 50: errs.append(f"{s['name']}: {k}")
            for k in ("fontSize", "pressedFontSize"):
                if k in cfg and not 2 <= cfg[k] <= 30: errs.append(f"{s['name']}: {k}")
            for k in ("borderRadius", "pressedBorderRadius"):
                if any(not 0 <= v <= 100 for v in cfg[k].values()): errs.append(f"{s['name']}: {k}")
            for k in ("backgroundColor", "pressedBackgroundColor", "contentColor", "pressedContentColor",
                      "borderColor", "pressedBorderColor"):
                if not 0 <= cfg[k] <= 0xFFFFFFFF: errs.append(f"{s['name']}: {k}")
    for s in layout["joystickStyles"]:
        for cfg in (s["lightStyle"], s["darkStyle"]):
            if not 0 <= cfg["alpha"] <= 1: errs.append("stick alpha")
            if not 0 <= cfg["backgroundShape"] <= 50 or not 0 <= cfg["joystickShape"] <= 50: errs.append("stick shape")
            if not 0 <= cfg["joystickSize"] <= 1: errs.append("stick size")
            if not 0 <= cfg["borderWidthRatio"] <= 50: errs.append("stick border")
    boxes = []
    W = aspect
    for layer in layout["layers"]:
        uuids.append(layer["uuid"])
        for b in layer.get("normalButtons", []):
            uuids.append(b["uuid"])
            p = b["position"]
            if not (0 <= p["x"] <= 10000 and 0 <= p["y"] <= 10000): errs.append(f"{b['text']['default']}: position")
            if b["buttonStyle"] not in style_ids: errs.append(f"{b['text']['default']}: unknown style")
            if b["buttonSize"]["widthPercentage"] < 100 or b["buttonSize"]["heightPercentage"] < 100:
                errs.append(f"{b['text']['default']}: size below upstream minimum")
            for e in b["clickEvents"]:
                if e["type"] in ("switch_layer", "show_layer", "hide_layer") and e["key"] not in layer_ids:
                    errs.append(f"{b['text']['default']}: unknown layer {e['key']}")
            w, h = b["_geom"]
            x0 = p["x"] / 10000 * (W - w); y0 = p["y"] / 10000 * (1 - h)
            boxes.append((b["text"]["default"], layer["uuid"], x0, y0, x0 + w, y0 + h))
        for j in layer.get("joystickButtons", []):
            uuids.append(j["uuid"])
            if j["joystickStyleId"] not in stick_ids: errs.append("stick style ref")
            if not 0 <= j["deadZoneRatio"] <= 0.9: errs.append("dead zone")
            if not 0 <= j["lockThreshold"] <= 1: errs.append("lock threshold")
            if j["sizePercentage"] < 2000: errs.append("stick below upstream minimum")
            w, h = j["_geom"]; p = j["position"]
            x0 = p["x"] / 10000 * (W - w); y0 = p["y"] / 10000 * (1 - h)
            boxes.append(("STICK", layer["uuid"], x0, y0, x0 + w, y0 + h))
    if len(uuids) != len(set(uuids)):
        errs.append("duplicate uuid")
    for i in range(len(boxes)):
        for k in range(i + 1, len(boxes)):
            a, b = boxes[i], boxes[k]
            if a[2] < b[4] - 1e-6 and b[2] < a[4] - 1e-6 and a[3] < b[5] - 1e-6 and b[3] < a[5] - 1e-6:
                errs.append(f"overlap at aspect {aspect:.2f}: {a[0]} / {b[0]}")
    if not strict:
        return errs
    eps = 1e-3   # positions are rounded to 1/10000 of the free range
    thumb = {L_ACT, L_MOVE}
    for name, lid, x0, y0, x1, y1 in boxes:
        if y0 < TOP_SAFE - eps:
            errs.append(f"{name} at {aspect:.2f}: inside the status bar strip (top {y0:.3f} < {TOP_SAFE})")
        if x0 < SIDE_SAFE - eps or x1 > W - SIDE_SAFE + eps:
            errs.append(f"{name} at {aspect:.2f}: inside a side cutout zone")
        if y0 < 0.30 and x0 < F3_CLEAR * W - eps:
            errs.append(f"{name} at {aspect:.2f}: covers the F3 text area (x {x0 / W:.2f} of width < {F3_CLEAR})")

    def gap(a, b):
        if a[1] in thumb and b[1] in thumb:   # circles (borderRadius 100 / round stick)
            ca = ((a[2] + a[4]) / 2, (a[3] + a[5]) / 2); cb = ((b[2] + b[4]) / 2, (b[3] + b[5]) / 2)
            d = ((ca[0] - cb[0]) ** 2 + (ca[1] - cb[1]) ** 2) ** 0.5
            return d - (a[4] - a[2]) / 2 - (b[4] - b[2]) / 2
        dx = max(b[2] - a[4], a[2] - b[4], 0.0); dy = max(b[3] - a[5], a[3] - b[5], 0.0)
        return (dx * dx + dy * dy) ** 0.5
    for i in range(len(boxes)):
        for k in range(i + 1, len(boxes)):
            a, b = boxes[i], boxes[k]
            g = gap(a, b)
            need = MIN_GAP if (a[1] in thumb and b[1] in thumb) else 0.03
            if g < need - eps:
                errs.append(f"{a[0]} / {b[0]} at {aspect:.2f}: gap {g:.3f} < {need}")
    # HIT is the button players mis-hit: keep it clearly apart from INV and JUMP.
    by = {bx[0]: bx for bx in boxes}
    for other in ("INV", "\u2191"):
        g = gap(by["HIT"], by[other])
        if g < 0.10 - eps:
            errs.append(f"HIT / {other} at {aspect:.2f}: gap {g:.3f} < 0.10")
    return errs


def strip(o):
    if isinstance(o, dict):
        return {k: strip(v) for k, v in o.items() if not k.startswith("_")}
    if isinstance(o, list):
        return [strip(v) for v in o]
    return o


def main():
    layout = build()
    errs = []
    # Positions are fixed for the 20:9 reference; check how they land on other phones:
    # full checks (overlap, status bar, side cutout, F3 area, spacing) at 20:9 and 2.4:1,
    # plus a no-overlap check on older 16:9 phones.
    errs += check(layout, 20 / 9) + check(layout, 2.4) + check(layout, 16 / 9, strict=False)
    if errs:
        print("layout check FAILED:\n  " + "\n  ".join(errs), file=sys.stderr)
        sys.exit(1)
    data = json.dumps(strip(layout), indent=2, ensure_ascii=False) + "\n"
    with open(OUT, "w", encoding="utf-8", newline="\n") as fp:
        fp.write(data)
    print(f"wrote {OUT} ({len(data)} bytes); checks passed at 20:9 and 2.4:1 (overlap also at 16:9)")


if __name__ == "__main__":
    main()
