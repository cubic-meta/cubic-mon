"""Generates the Android icon assets from the cubic mon logo.

Usage (from the repository root):
    python3 branding/generate_assets.py

Needs Pillow. The source logo is the symbol on its own (no wordmark), so the symbol is
found by trimming the transparent margins.
"""
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / "branding" / "logo.png"
RES = ROOT / "app" / "src" / "main" / "res"
STORE_ICON = ROOT / "fastlane" / "metadata" / "android" / "en-US" / "images" / "icon.png"

DENSITIES = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}


def symbol() -> Image.Image:
    logo = Image.open(SOURCE).convert("RGBA")
    # Ignore nearly transparent fringe pixels when trimming.
    bbox = logo.getchannel("A").point(lambda a: 255 if a > 24 else 0).getbbox()
    return logo.crop(bbox)


def fit(img: Image.Image, box: int) -> Image.Image:
    scale = box / max(img.size)
    return img.resize((round(img.width * scale), round(img.height * scale)), Image.LANCZOS)


def centered(img: Image.Image, size: int, fraction: float) -> Image.Image:
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    small = fit(img, round(size * fraction))
    canvas.paste(small, ((size - small.width) // 2, (size - small.height) // 2), small)
    return canvas


def white_silhouette(img: Image.Image) -> Image.Image:
    mask = Image.new("RGBA", img.size, (255, 255, 255, 0))
    mask.putalpha(img.getchannel("A"))
    return mask


def save(img: Image.Image, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    img.save(path, optimize=True)
    print("wrote", path.relative_to(ROOT))


def store_icon(mark: Image.Image) -> Image.Image:
    """The 512 px icon of the F-Droid listing: the launcher icon as a full square."""
    icon = Image.new("RGBA", (512, 512), (255, 255, 255, 255))
    icon.alpha_composite(centered(mark, 512, 0.62))
    return icon.convert("RGB")


def main() -> None:
    mark = symbol()
    for density, factor in DENSITIES.items():
        # Adaptive launcher icon: 108dp canvas, symbol inside the 66dp safe zone.
        foreground = centered(mark, round(108 * factor), 0.58)
        save(foreground, RES / f"mipmap-{density}" / "ic_launcher_foreground.png")
        save(white_silhouette(foreground), RES / f"mipmap-{density}" / "ic_launcher_monochrome.png")
        # Status bar placeholder until the first speed is drawn: 24dp, white silhouette.
        save(white_silhouette(centered(mark, round(24 * factor), 0.92)), RES / f"drawable-{density}" / "ic_stat_mon.png")
    # Symbol for the in-app top bar.
    save(fit(mark, 256), RES / "drawable-nodpi" / "mon_symbol.png")
    save(store_icon(mark), STORE_ICON)


if __name__ == "__main__":
    main()
