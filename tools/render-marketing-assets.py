#!/usr/bin/env python3
"""Render Stet Play Store / F-Droid cards and framed README screenshots (Editorial Bookshop palette)."""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
from typing import Sequence

from PIL import Image, ImageDraw, ImageFilter, ImageFont

CARD_WIDTH = 1080
CARD_HEIGHT = 1920

FONT_CANDIDATES_BOLD = (
    "/usr/share/fonts/truetype/dejavu/DejaVuSerif-Bold.ttf",
    "/usr/share/fonts/TTF/OpenSans-ExtraBold.ttf",
    "/usr/share/fonts/truetype/liberation/LiberationSerif-Bold.ttf",
)
FONT_CANDIDATES_REG = (
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
    "/usr/share/fonts/TTF/OpenSans-SemiBold.ttf",
    "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf",
)


@dataclass(frozen=True)
class BackdropTheme:
    grad_top: tuple[int, int, int]
    grad_bottom: tuple[int, int, int]
    title_color: str
    subtitle_color: str
    shadow_rgba: tuple[int, int, int, int]
    bezel_color: str


BACKDROPS: dict[str, BackdropTheme] = {
    "terracotta": BackdropTheme(
        grad_top=(156, 65, 36),
        grad_bottom=(74, 26, 13),
        title_color="#FDF8F2",
        subtitle_color="#FFDBD0",
        shadow_rgba=(24, 8, 4, 130),
        bezel_color="#231915",
    ),
    "paper": BackdropTheme(
        grad_top=(253, 248, 242),
        grad_bottom=(236, 226, 215),
        title_color="#211A16",
        subtitle_color="#53443D",
        shadow_rgba=(33, 26, 22, 68),
        bezel_color="#2B211C",
    ),
    "sage": BackdropTheme(
        grad_top=(71, 99, 81),
        grad_bottom=(31, 49, 38),
        title_color="#F6FBF7",
        subtitle_color="#C9E9D1",
        shadow_rgba=(10, 24, 16, 130),
        bezel_color="#1B2620",
    ),
}


@dataclass(frozen=True)
class SlideSpec:
    order: int
    key: str
    scenario: str
    ui_theme: str
    backdrop: str
    copy: dict[str, tuple[str, str]]


SLIDES: list[SlideSpec] = [
    SlideSpec(
        order=1,
        key="shelf",
        scenario="shelf",
        ui_theme="light",
        backdrop="terracotta",
        copy={
            "en": ("Your ranked book shelf", "Podium, tiers, and instant filters"),
            "it": ("La tua libreria classificata", "Podio, fasce e filtri istantanei"),
            "es": ("Tu estantería ordenada", "Podio, niveles y filtros rápidos"),
        },
    ),
    SlideSpec(
        order=2,
        key="duel",
        scenario="duel",
        ui_theme="dark",
        backdrop="paper",
        copy={
            "en": ("Settle favorites by duel", "Glicko ratings and Quick Place"),
            "it": ("Scegli con rapidi duelli", "Classifica Glicko e Posiziona"),
            "es": ("Elige en duelos rápidos", "Puntuación Glicko y Ubicación"),
        },
    ),
    SlideSpec(
        order=3,
        key="discover",
        scenario="discover",
        ui_theme="light",
        backdrop="sage",
        copy={
            "en": ("Private Taste DNA", "On-device CC0 graph recommendations"),
            "it": ("DNA letterario privato", "Consigli dal grafo CC0 sul dispositivo"),
            "es": ("ADN lector privado", "Recomendaciones locales con grafo CC0"),
        },
    ),
    SlideSpec(
        order=4,
        key="plan",
        scenario="plan",
        ui_theme="dark",
        backdrop="paper",
        copy={
            "en": ("Balanced reading plans", "Series order, diversity, and your TBR"),
            "it": ("Piani di lettura bilanciati", "Ordine serie, varietà e lista Da leggere"),
            "es": ("Planes de lectura a medida", "Orden de sagas, variedad y tu TBR"),
        },
    ),
    SlideSpec(
        order=5,
        key="detail",
        scenario="detail",
        ui_theme="light",
        backdrop="terracotta",
        copy={
            "en": ("Every book in context", "Duel stats, notes, and Play previews"),
            "it": ("Ogni libro nel dettaglio", "Statistiche, note e anteprime Play"),
            "es": ("Cada libro en contexto", "Estadísticas, notas y vistas previas"),
        },
    ),
    SlideSpec(
        order=6,
        key="settings",
        scenario="settings",
        ui_theme="dark",
        backdrop="sage",
        copy={
            "en": ("Private and customizable", "StoryGraph import, sources, and themes"),
            "it": ("Privata e personalizzabile", "Import StoryGraph, fonti e temi"),
            "es": ("Privada y personalizable", "Importación StoryGraph, fuentes y temas"),
        },
    ),
]

README_SCENARIOS = ("shelf", "duel", "discover")

LISTING_LOCALES = {
    "en": "en-US",
    "it": "it-IT",
    "es": "es-ES",
}


def load_font(candidates: Sequence[str], size: int) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    for path in candidates:
        if Path(path).is_file():
            return ImageFont.truetype(path, size)
    return ImageFont.load_default()


def rounded_rect_mask(width: int, height: int, radius: int, scale: int = 3) -> Image.Image:
    big = Image.new("L", (width * scale, height * scale), 0)
    draw = ImageDraw.Draw(big)
    draw.rounded_rectangle(
        (0, 0, width * scale - 1, height * scale - 1),
        radius=radius * scale,
        fill=255,
    )
    return big.resize((width, height), Image.Resampling.LANCZOS)


def vertical_gradient(width: int, height: int, top: tuple[int, int, int], bottom: tuple[int, int, int]) -> Image.Image:
    img = Image.new("RGBA", (width, height))
    draw = ImageDraw.Draw(img)
    for y in range(height):
        t = y / max(height - 1, 1)
        r = int(top[0] + (bottom[0] - top[0]) * t)
        g = int(top[1] + (bottom[1] - top[1]) * t)
        b = int(top[2] + (bottom[2] - top[2]) * t)
        draw.line([(0, y), (width, y)], fill=(r, g, b, 255))
    return img


def compose_phone_mockup(
    screenshot_path: Path,
    screen_w: int,
    bezel: int,
    screen_radius: int,
    bezel_color: str,
) -> tuple[Image.Image, int, int]:
    raw = Image.open(screenshot_path).convert("RGBA")
    scale = screen_w / raw.width
    screen_h = round(raw.height * scale)
    resized = raw.resize((screen_w, screen_h), Image.Resampling.LANCZOS)

    mask = rounded_rect_mask(screen_w, screen_h, screen_radius)
    outer_w = screen_w + 2 * bezel
    outer_h = screen_h + 2 * bezel
    outer_radius = screen_radius + bezel

    frame = Image.new("RGBA", (outer_w, outer_h), (0, 0, 0, 0))
    draw = ImageDraw.Draw(frame)
    draw.rounded_rectangle((0, 0, outer_w - 1, outer_h - 1), radius=outer_radius, fill=bezel_color)
    frame.paste(resized, (bezel, bezel), mask)
    return frame, outer_w, outer_h


def make_drop_shadow(outer_w: int, outer_h: int, outer_radius: int, color: tuple[int, int, int, int], blur: int, pad: int) -> Image.Image:
    w = outer_w + 2 * pad
    h = outer_h + 2 * pad
    shape = rounded_rect_mask(outer_w, outer_h, outer_radius)
    alpha = Image.new("L", (w, h), 0)
    alpha.paste(shape, (pad, pad))
    alpha = alpha.filter(ImageFilter.GaussianBlur(blur))
    r, g, b, max_a = color
    scaled = alpha.point(lambda p: int(p * max_a / 255))
    shadow = Image.new("RGBA", (w, h), (r, g, b, 0))
    shadow.putalpha(scaled)
    return shadow


def alpha_paste_clipped(canvas: Image.Image, overlay: Image.Image, x: int, y: int) -> None:
    sx0, sy0 = max(0, -x), max(0, -y)
    dx0, dy0 = max(0, x), max(0, y)
    w = min(overlay.width - sx0, canvas.width - dx0)
    h = min(overlay.height - sy0, canvas.height - dy0)
    if w <= 0 or h <= 0:
        return
    canvas.alpha_composite(overlay.crop((sx0, sy0, sx0 + w, sy0 + h)), (dx0, dy0))


def render_store_card(raw_dir: Path, play_dir: Path, locale: str, slide: SlideSpec) -> Path | None:
    raw_path = raw_dir / f"{locale}-{slide.scenario}-{slide.ui_theme}.png"
    if not raw_path.exists():
        return None
    theme = BACKDROPS[slide.backdrop]
    headline, subtitle = slide.copy[locale]

    canvas = vertical_gradient(CARD_WIDTH, CARD_HEIGHT, theme.grad_top, theme.grad_bottom)
    draw = ImageDraw.Draw(canvas)
    title_font = load_font(FONT_CANDIDATES_BOLD, 64)
    sub_font = load_font(FONT_CANDIDATES_REG, 32)

    draw.text((CARD_WIDTH // 2, 130), headline, fill=theme.title_color, font=title_font, anchor="mm")
    draw.text((CARD_WIDTH // 2, 220), subtitle, fill=theme.subtitle_color, font=sub_font, anchor="mm")

    phone_top = 330
    screen_w = 840
    bezel = 22
    screen_radius = 46
    phone, outer_w, outer_h = compose_phone_mockup(raw_path, screen_w, bezel, screen_radius, theme.bezel_color)
    phone_x = (CARD_WIDTH - outer_w) // 2

    pad = 80
    shadow = make_drop_shadow(outer_w, outer_h, screen_radius + bezel, theme.shadow_rgba, blur=36, pad=pad)
    alpha_paste_clipped(canvas, shadow, phone_x - pad, phone_top - pad + 24)
    alpha_paste_clipped(canvas, phone, phone_x, phone_top)

    out_dir = play_dir / LISTING_LOCALES[locale] / "graphics" / "phone-screenshots"
    out_dir.mkdir(parents=True, exist_ok=True)
    out_path = out_dir / f"{slide.order}-{slide.key}.png"
    canvas.convert("RGB").save(out_path, format="PNG", optimize=True)
    return out_path


def render_readme_phone(raw_path: Path, out_path: Path) -> Path | None:
    if not raw_path.exists():
        return None
    phone, outer_w, outer_h = compose_phone_mockup(raw_path, screen_w=540, bezel=16, screen_radius=34, bezel_color="#231915")
    pad_x, pad_top, pad_bottom = 26, 18, 34
    canvas = Image.new("RGBA", (outer_w + 2 * pad_x, outer_h + pad_top + pad_bottom), (0, 0, 0, 0))
    shadow_pad = 40
    shadow = make_drop_shadow(outer_w, outer_h, 50, color=(33, 26, 22, 64), blur=16, pad=shadow_pad)
    alpha_paste_clipped(canvas, shadow, pad_x - shadow_pad, pad_top - shadow_pad + 10)
    alpha_paste_clipped(canvas, phone, pad_x, pad_top)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(out_path, format="PNG", optimize=True)
    return out_path


def required_captures(locales: Sequence[str]) -> list[tuple[str, str, str]]:
    seen: set[tuple[str, str, str]] = set()
    ordered: list[tuple[str, str, str]] = []

    def add(loc: str, theme: str, scenario: str) -> None:
        key = (loc, theme, scenario)
        if key not in seen:
            seen.add(key)
            ordered.append(key)

    for loc in locales:
        if loc == "en":
            for sc in README_SCENARIOS:
                add("en", "light", sc)
                add("en", "dark", sc)
        for slide in SLIDES:
            add(loc, slide.ui_theme, slide.scenario)
    return ordered


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--raw-dir", type=Path)
    parser.add_argument("--readme-dir", type=Path)
    parser.add_argument("--play-dir", type=Path)
    parser.add_argument("--list-captures", nargs="+", metavar="LOCALE")
    args = parser.parse_args()

    if args.list_captures:
        for loc, theme, sc in required_captures(args.list_captures):
            print(f"{loc} {theme} {sc}")
        return

    if not (args.raw_dir and args.readme_dir and args.play_dir):
        parser.error("--raw-dir, --readme-dir, and --play-dir are required")

    for sc in README_SCENARIOS:
        for theme in ("light", "dark"):
            render_readme_phone(args.raw_dir / f"en-{sc}-{theme}.png", args.readme_dir / f"{sc}-{theme}.png")

    for locale in LISTING_LOCALES:
        for slide in SLIDES:
            render_store_card(args.raw_dir, args.play_dir, locale, slide)


if __name__ == "__main__":
    main()
