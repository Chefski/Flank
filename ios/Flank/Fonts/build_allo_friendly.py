"""Builds the app's fonts from Allo v1.2.5 (https://github.com/joshpuckett/allo).

SwiftUI can't set a custom variation axis and keep live Dynamic Type, so roundness
is fixed at 50, Allo's default ("Friendly"). Weight and optical size stay variable.
Allo's obliques are separate static fonts; they join the same family here so that
`.italic()` finds them. The regular one is needed even where only bolder italics are
used: SwiftUI resolves the italic first, then the weight.

Put AlloVariable.ttf and Allo-{Oblique,SemiBoldOblique,BoldOblique}.otf in one folder:

    pip install fonttools==4.59.0
    python build_allo_friendly.py <source folder> <output folder>
"""
import sys
from pathlib import Path

from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

ROUNDNESS = 50
FAMILY = "Allo Friendly"
POSTSCRIPT = "AlloFriendly"


def set_name(font, name_id, value):
    font["name"].removeNames(nameID=name_id)
    font["name"].setName(value, name_id, 3, 1, 0x409)


def build_variable(source, output):
    font = TTFont(source)
    # Keep one named instance per weight (the Display set duplicates them at a fixed
    # optical size) and move them to our roundness, or the instancer drops them.
    fvar = font["fvar"]
    fvar.instances = [i for i in fvar.instances if i.coordinates["opsz"] == 14]
    for instance in fvar.instances:
        instance.coordinates["ROND"] = ROUNDNESS
    font = instancer.instantiateVariableFont(font, {"ROND": ROUNDNESS})
    # Distinct family name: this is a modified build, not the upstream font.
    for record in list(font["name"].names):
        old = str(record)
        new = old.replace("AlloVariable", POSTSCRIPT).replace("Allo Variable", FAMILY)
        if new != old:
            font["name"].setName(new, record.nameID, record.platformID, record.platEncID, record.langID)
    font.save(output)


def build_oblique(source, output, style):
    font = TTFont(source)
    postscript = f"{POSTSCRIPT}-{style.replace(' ', '')}"
    set_name(font, 1, f"{FAMILY} {style}")
    set_name(font, 2, "Regular")
    set_name(font, 3, f"{FAMILY} {style}")
    set_name(font, 4, f"{FAMILY} {style}")
    set_name(font, 6, postscript)
    set_name(font, 16, FAMILY)
    set_name(font, 17, style)
    cff = font["CFF "].cff
    cff.fontNames[0] = postscript
    cff.topDictIndex[0].FamilyName = FAMILY
    cff.topDictIndex[0].FullName = f"{FAMILY} {style}"
    font.save(output)


if __name__ == "__main__":
    source, output = Path(sys.argv[1]), Path(sys.argv[2])
    build_variable(source / "AlloVariable.ttf", output / "AlloFriendly.ttf")
    build_oblique(source / "Allo-Oblique.otf", output / "AlloFriendly-Oblique.otf", "Oblique")
    build_oblique(source / "Allo-SemiBoldOblique.otf", output / "AlloFriendly-SemiBoldOblique.otf", "SemiBold Oblique")
    build_oblique(source / "Allo-BoldOblique.otf", output / "AlloFriendly-BoldOblique.otf", "Bold Oblique")
