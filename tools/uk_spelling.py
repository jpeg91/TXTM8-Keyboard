# tools/uk_spelling.py
"""
American to British spelling, for building the English (UK) dictionary.

to_gb("color") -> "colour". Words that need no change come back as they are.

Only spellings that are wrong in Britain are changed. Words that are fine in both countries
(tire, check, license, program, curb, meter, judgment, toward ...) are left alone, because the
British form of those either does not exist or means something different, and the frequency list
already holds the genuinely British words (tyre, cheque, kerb ...) with their own counts.

Used by tools/build_dictionary.py for the UK half of the dictionary. Checked by tools/test_uk_spelling.py.
"""
from itertools import product

# ---- -or -> -our: color -> colour --------------------------------------------------------------
# base -> (prefixes, suffixes). Only the listed forms change, so "humorous", "laboratory",
# "honorary", "rigorous", "glamorous" and "collaborator" are left alone.
_BASIC = ["", "s", "ed", "ing"]
_OUR = {
    "color": (["", "dis", "water", "techni", "multi", "re", "un"], _BASIC + ["ful", "fully", "less", "ist", "ists", "ings"]),
    "favor": (["", "dis"], _BASIC + ["ite", "ites", "able", "ably", "itism"]),
    "honor": (["", "dis"], _BASIC + ["able", "ably"]),
    "humor": ([""], _BASIC + ["ist", "ists", "less"]),
    "labor": ([""], _BASIC + ["er", "ers"]),
    "neighbor": ([""], _BASIC + ["hood", "hoods", "ly"]),
    "behavior": ([""], ["", "s", "al", "ally", "ist", "ists"]),
    "flavor": ([""], _BASIC + ["ful", "less", "ings"]),
    "harbor": ([""], _BASIC),
    "rumor": ([""], _BASIC),
    "vapor": ([""], ["", "s"]),
    "savior": ([""], ["", "s"]),
    "savor": ([""], _BASIC + ["y", "ies"]),
    "odor": ([""], ["", "s", "less"]),
    "armor": ([""], _BASIC + ["y", "er", "ers"]),
    "candor": ([""], [""]),
    "clamor": ([""], _BASIC),
    "endeavor": ([""], _BASIC),
    "fervor": ([""], [""]),
    "parlor": ([""], ["", "s"]),
    "rigor": ([""], ["", "s"]),
    "splendor": ([""], ["", "s"]),
    "tumor": ([""], ["", "s"]),
    "valor": ([""], [""]),
    "vigor": ([""], [""]),
    "ardor": ([""], [""]),
    "demeanor": ([""], ["", "s"]),
    "succor": ([""], _BASIC),
    "arbor": ([""], ["", "s"]),
    "rancor": ([""], [""]),
}

# ---- -er -> -re: center -> centre ---------------------------------------------------------------
# (american stem, british stem, suffix pairs). "meter" is left alone: a meter that measures
# something is spelled that way in Britain too, and "metre" is already in the list.
_RE = [
    ("center", "centre", [("", ""), ("s", "s"), ("ed", "d"), ("ing", "ing"), ("piece", "piece"), ("pieces", "pieces"), ("fold", "fold")]),
    ("epicenter", "epicentre", [("", ""), ("s", "s")]),
    ("theater", "theatre", [("", ""), ("s", "s"), ("goer", "goer"), ("goers", "goers")]),
    ("liter", "litre", [("", ""), ("s", "s")]),
    ("milliliter", "millilitre", [("", ""), ("s", "s")]),
    ("kilometer", "kilometre", [("", ""), ("s", "s")]),
    ("centimeter", "centimetre", [("", ""), ("s", "s")]),
    ("millimeter", "millimetre", [("", ""), ("s", "s")]),
    ("nanometer", "nanometre", [("", ""), ("s", "s")]),
    ("fiber", "fibre", [("", ""), ("s", "s"), ("glass", "glass")]),
    ("somber", "sombre", [("", "")]),
    ("caliber", "calibre", [("", ""), ("s", "s")]),
    ("saber", "sabre", [("", ""), ("s", "s")]),
    ("specter", "spectre", [("", ""), ("s", "s")]),
    ("luster", "lustre", [("", "")]),
    ("meager", "meagre", [("", "")]),
    ("maneuver", "manoeuvre", [("", ""), ("s", "s"), ("ed", "d"), ("ing", "ing")]),
]

# ---- doubled l: traveled -> travelled ------------------------------------------------------------
_L_STEMS = [
    "travel", "cancel", "label", "model", "level", "fuel", "marvel", "quarrel", "rival", "tunnel", "shovel",
    "unravel", "ravel", "snorkel", "channel", "panel", "libel", "imperil", "revel", "swivel", "shrivel",
    "grovel", "bevel", "jewel", "signal", "total", "dial", "equal", "marshal", "initial", "pedal", "yodel",
    "duel", "gravel", "counsel",
]
_L_PEOPLE = {"travel", "model", "level"}  # traveler -> traveller

# ---- single words and small families -------------------------------------------------------------
_WORDS = {
    # -ense -> -ence, -og -> -ogue
    "defense": "defence", "defenses": "defences", "defenseless": "defenceless",
    "offense": "offence", "offenses": "offences", "pretense": "pretence", "pretenses": "pretences",
    "catalog": "catalogue", "catalogs": "catalogues", "cataloged": "catalogued", "cataloging": "cataloguing",
    "analog": "analogue", "monolog": "monologue", "monologs": "monologues", "epilog": "epilogue", "prolog": "prologue",
    # l / ll
    "counselor": "counsellor", "counselors": "counsellors", "jewelry": "jewellery", "marvelous": "marvellous",
    "marvelously": "marvellously", "woolen": "woollen", "skillful": "skilful", "skillfully": "skilfully",
    "willful": "wilful", "willfully": "wilfully",
    "fulfill": "fulfil", "fulfills": "fulfils", "fulfillment": "fulfilment",
    "enroll": "enrol", "enrolls": "enrols", "enrollment": "enrolment", "enrollments": "enrolments",
    "installment": "instalment", "installments": "instalments", "appall": "appal", "appalls": "appals",
    "distill": "distil", "distills": "distils", "instill": "instil", "instills": "instils", "enthrall": "enthral",
    # everyday words
    "gray": "grey", "grays": "greys", "grayed": "greyed", "graying": "greying", "grayish": "greyish",
    "mom": "mum", "moms": "mums", "mommy": "mummy", "mommies": "mummies",
    "pajamas": "pyjamas", "pajama": "pyjama", "aluminum": "aluminium",
    "plow": "plough", "plows": "ploughs", "plowed": "ploughed", "plowing": "ploughing", "snowplow": "snowplough",
    "skeptic": "sceptic", "skeptics": "sceptics", "skeptical": "sceptical", "skeptically": "sceptically",
    "skepticism": "scepticism",
    "sulfur": "sulphur", "sulfate": "sulphate", "sulfuric": "sulphuric", "sulfide": "sulphide",
    "cozy": "cosy", "cozier": "cosier", "coziest": "cosiest",
    "donut": "doughnut", "donuts": "doughnuts", "mustache": "moustache", "mustaches": "moustaches",
    "aging": "ageing", "artifact": "artefact", "artifacts": "artefacts",
    "airplane": "aeroplane", "airplanes": "aeroplanes", "tidbit": "titbit", "tidbits": "titbits",
    "omelet": "omelette", "omelets": "omelettes", "chili": "chilli", "chilis": "chillis",
    "carburetor": "carburettor", "mold": "mould", "molds": "moulds", "molded": "moulded", "molding": "moulding",
    "moldy": "mouldy", "smolder": "smoulder", "smoldering": "smouldering", "smoldered": "smouldered",
    "sizable": "sizeable", "cesarean": "caesarean", "eon": "aeon", "eons": "aeons",
    # medical and scientific ae / oe
    "diarrhea": "diarrhoea", "anesthesia": "anaesthesia", "anesthetic": "anaesthetic", "anemia": "anaemia",
    "anemic": "anaemic", "esophagus": "oesophagus", "estrogen": "oestrogen", "fetus": "foetus", "fetal": "foetal",
    "hemoglobin": "haemoglobin", "hemorrhage": "haemorrhage", "hemorrhoids": "haemorrhoids",
    "leukemia": "leukaemia", "pediatric": "paediatric", "pediatrician": "paediatrician", "orthopedic": "orthopaedic",
    "gynecologist": "gynaecologist", "gynecology": "gynaecology", "edema": "oedema", "feces": "faeces",
    "fecal": "faecal", "ameba": "amoeba", "encyclopedia": "encyclopaedia", "archeology": "archaeology",
    "archeological": "archaeological", "paleontology": "palaeontology",
}

# ---- -ize -> -ise, -yze -> -yse ------------------------------------------------------------------
_IZE_ENDINGS = [
    ("izations", "isations"), ("ization", "isation"), ("izable", "isable"), ("izers", "isers"), ("izer", "iser"),
    ("izing", "ising"), ("ized", "ised"), ("izes", "ises"), ("ize", "ise"),
    ("yzers", "ysers"), ("yzer", "yser"), ("yzing", "ysing"), ("yzed", "ysed"), ("yzes", "yses"), ("yze", "yse"),
]
# Words that end in "ize" but are not -ize verbs: these keep their z (size, prize, seize ...), and so do names.
_IZE_KEEP = {"belize", "swayze", "grendizer"}
for _stem in ["size", "prize", "seize", "capsize", "outsize", "oversize", "downsize", "upsize", "resize", "maize",
              "baize", "assize", "bize", "cize"]:
    _IZE_KEEP.add(_stem)
    _IZE_KEEP.add(_stem + "s")
    _IZE_KEEP.add(_stem + "d")
    _IZE_KEEP.add(_stem[:-1] + "ing")  # sizing, seizing, prizing ...
    _IZE_KEEP.add(_stem + "r")
    _IZE_KEEP.add(_stem + "rs")


def _build_table():
    t = dict(_WORDS)
    for base, (prefixes, suffixes) in _OUR.items():
        stem = base[:-2]  # color -> col
        for pre, suf in product(prefixes, suffixes):
            t[pre + base + suf] = pre + stem + "our" + suf
    for us, gb, pairs in _RE:
        for us_suf, gb_suf in pairs:
            # centre + ing is "centring", manoeuvre + ing is "manoeuvring": the final e is dropped before -ing
            t[us + us_suf] = (gb[:-1] if gb_suf == "ing" else gb) + gb_suf
    for stem in _L_STEMS:
        for suf in ("ed", "ing"):
            t[stem + suf] = stem + "l" + suf
        if stem in _L_PEOPLE:
            for suf in ("er", "ers"):
                t[stem + suf] = stem + "l" + suf
    # a stem that already ends in l: "signal" + "ed" is "signaled", which is right; "label" + "ed" is "labeled", also right.
    # "counsel" also takes -ing / -ed / -or (counseling, counseled; -or is in _WORDS).
    # "channel" etc. follow the same pattern; "total" and "dial" end in al, so "totaled" is total + ed too.
    return t


_TABLE = _build_table()


def to_gb(word: str) -> str:
    """The British spelling of a lower-case word, or the word itself if it has no different British spelling."""
    hit = _TABLE.get(word)
    if hit is not None:
        return hit
    if word in _IZE_KEEP:
        return word
    for us, gb in _IZE_ENDINGS:
        if word.endswith(us) and len(word) > len(us) + 1:
            return word[: -len(us)] + gb
    return word
