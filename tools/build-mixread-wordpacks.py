#!/usr/bin/env python3
"""Build and validate compressed MixRead schema v2 English wordpacks (R16 / v2-rewrite).

Reads plain TSV sources from tools/wordpack-sources/ (kept OUTSIDE src/main/resources/
so raw sources are never packaged into the APK), verifies zero ID/surface collisions against
all 267 legacy immutable entries, assigns calibrated 6-stage Krashen i+1 tiers (G1..G6),
writes reproducible minified sharded .json.gz packs (<= 2,500 entries/shard, total <= 200 KB),
writes tier-map.json sidecar for all 267 legacy IDs, updates manifest.json inside
core-mixread/src/main/resources/mixread/, and prints real novel & classics coverage reports.
"""

from __future__ import annotations

import collections
import gzip
import io
import json
import re
import subprocess
import sys
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC_DIR = ROOT / "tools" / "wordpack-sources"
OUT_DIR = ROOT / "core-mixread" / "src" / "main" / "resources" / "mixread"
CURATED_KT = ROOT / "core-mixread" / "src" / "main" / "kotlin" / "io" / "mixread" / "core" / "lexicon" / "CuratedWords.kt"
ASSETS_DIR = ROOT / "app" / "src" / "main" / "assets" / "mixread"
REAL_NOVEL_DIR = Path(r"E:\DevTools\MixReadArtifacts\rmx3700-r9-backup\external_files\files\book_cache")

LEGACY_FILES = ["wordpacks.json", "novel-daily.json", "exam-practice.json"]
ID_PATTERN = re.compile(r"^[a-z0-9][a-z0-9-]{0,47}$")
BCP47_PATTERN = re.compile(r"^[a-z]{2,3}(-[A-Za-z0-9]{2,8})*$")
ALLOWED_POS = {"n.", "v.", "adj.", "adv.", "短语", "名词短语", "prep.", "conj.", "pron.", "interj.", "num.", "句子"}
ALLOWED_CONTEXTS = {"word-boundary", "anchored", "completed-action"}

MAX_ENTRIES_PER_SHARD = 2_500
MAX_UNCOMPRESSED_BYTES = 1_048_576
TOTAL_NEW_GZ_BUDGET_BYTES = 200 * 1024

PACK_SPECS = [
    {
        "id": "novel-core-ext",
        "out_file": "novel-core-ext.json.gz",
        "bundle": "base",
        "domain": "general",
        "displayName": "小说核心扩展",
        "description": "覆盖情绪、动作、对话、感官、环境、时间逻辑与现代都市高频词。",
        "tags": ["general", "novel", "core"],
        "sources": [
            "core_01_emotion_mind.tsv",
            "core_02_action_state.tsv",
            "core_03_dialogue_expression.tsv",
            "core_04_body_senses.tsv",
            "core_05_nature_environment.tsv",
            "core_06_time_degree_logic.tsv",
            "core_07_modern_daily.tsv",
            "core_08_abstract_narrative.tsv",
        ],
    },
    {
        "id": "novel-core-ext",
        "out_file": "novel-core-ext-2.json.gz",
        "bundle": "base",
        "domain": "general",
        "displayName": "小说核心扩展（二）",
        "description": "补齐高频叙事盲区、日常核心、高阶动词连接词与古典白话桥接词。",
        "tags": ["general", "novel", "core"],
        "sources": [
            "core_09_blindspots_and_everyday.tsv",
            "core_10_discourse_and_verbs.tsv",
            "core_11_classical_vernacular.tsv",
        ],
    },
    {
        "id": "office-tech",
        "out_file": "office-tech.json.gz",
        "bundle": "optional",
        "domain": "technical",
        "displayName": "职场科技",
        "description": "办公协作、产品规划、系统架构、云原生与AI工程高频词汇。",
        "tags": ["technical", "office", "engineering"],
        "sources": [
            "office_01_tech_workplace.tsv",
            "office_02_workplace_engineering.tsv",
        ],
    },
    {
        "id": "novel-genre",
        "out_file": "novel-genre-ext.json.gz",
        "bundle": "optional",
        "domain": "general",
        "displayName": "题材高频（仙侠/科幻/悬疑）",
        "description": "玄幻仙侠古风、硬科幻天体物理、军事、悬疑律政与医学生物词汇。",
        "tags": ["general", "genre", "xianxia", "scifi", "mystery"],
        "sources": [
            "genre_01_xianxia_historical.tsv",
            "genre_02_scifi_mystery.tsv",
            "genre_03_scifi_academic_ext.tsv",
        ],
    },
]

MANIFEST_RESOURCES = [
    {"file": "wordpacks.json", "bundle": "base"},
    {"file": "novel-core-ext.json.gz", "bundle": "base", "packId": "novel-core-ext"},
    {"file": "novel-core-ext-2.json.gz", "bundle": "base", "packId": "novel-core-ext"},
    {"file": "novel-daily.json", "bundle": "optional", "packId": "novel-daily"},
    {"file": "exam-practice.json", "bundle": "optional", "packId": "exam-practice"},
    {"file": "office-tech.json.gz", "bundle": "optional", "packId": "office-tech"},
    {"file": "novel-genre-ext.json.gz", "bundle": "optional", "packId": "novel-genre"},
]

# --- Original, copyright-free 6-tier English proficiency calibration sets (G1..G6) ---
# G1: Primary school / CEFR A1 ultra-basic everyday vocabulary (safely muted by "高中已稳"+)
G1_WORDS = {
    "a", "an", "the", "i", "you", "he", "she", "it", "we", "they", "me", "him", "her", "us", "them",
    "my", "your", "his", "its", "our", "their", "this", "that", "these", "those", "who", "what", "when",
    "where", "why", "how", "yes", "no", "not", "all", "any", "some", "many", "much", "more", "most",
    "few", "little", "other", "another", "each", "every", "both", "very", "too", "also", "just", "only",
    "still", "again", "already", "always", "never", "often", "sometimes", "here", "there", "now", "then",
    "today", "tomorrow", "yesterday", "morning", "afternoon", "evening", "night", "day", "week", "month",
    "year", "time", "hour", "minute", "second", "clock", "spring", "summer", "autumn", "fall", "winter",
    "boy", "girl", "man", "men", "woman", "women", "child", "children", "kid", "baby", "person", "people",
    "family", "father", "dad", "mother", "mom", "parent", "parents", "brother", "sister", "son", "daughter",
    "uncle", "aunt", "cousin", "grandpa", "grandma", "husband", "wife", "friend", "teacher", "student",
    "doctor", "nurse", "driver", "farmer", "worker", "police", "king", "queen", "prince", "princess",
    "cat", "dog", "bird", "fish", "duck", "chicken", "pig", "cow", "sheep", "horse", "rabbit", "mouse",
    "bear", "lion", "tiger", "monkey", "elephant", "panda", "frog", "bee", "ant", "snake", "wolf", "fox",
    "animal", "pet", "egg", "meat", "beef", "pork", "rice", "noodle", "noodles", "bread", "cake", "cookie",
    "candy", "sugar", "salt", "oil", "soup", "milk", "tea", "coffee", "juice", "water", "wine", "beer",
    "apple", "banana", "orange", "pear", "grape", "peach", "lemon", "melon", "fruit", "vegetable", "tomato",
    "potato", "carrot", "onion", "corn", "bean", "food", "meal", "breakfast", "lunch", "dinner", "ice",
    "sun", "moon", "star", "sky", "cloud", "rain", "snow", "wind", "fire", "air", "earth", "world",
    "land", "hill", "mountain", "river", "lake", "sea", "ocean", "beach", "island", "forest", "wood",
    "tree", "grass", "flower", "leaf", "leaves", "seed", "stone", "rock", "sand", "dirt", "mud", "gold",
    "silver", "iron", "glass", "paper", "plastic", "cloth", "rainy", "sunny", "windy", "cloudy", "snowy",
    "home", "house", "room", "bedroom", "bathroom", "kitchen", "living room", "garden", "yard", "floor",
    "wall", "roof", "door", "window", "stairs", "table", "desk", "chair", "bed", "sofa", "lamp", "light",
    "box", "bag", "basket", "bottle", "cup", "bowl", "plate", "spoon", "fork", "knife", "mirror", "clock",
    "phone", "computer", "tv", "radio", "camera", "watch", "key", "lock", "ring", "toy", "ball", "kite",
    "book", "page", "pen", "pencil", "ruler", "eraser", "map", "letter", "card", "picture", "photo", "gift",
    "shirt", "pants", "coat", "jacket", "dress", "skirt", "hat", "cap", "shoe", "shoes", "sock", "socks",
    "clothes", "pocket", "umbrella", "soap", "towel", "brush", "comb",
    "car", "bus", "train", "plane", "airplane", "ship", "boat", "bike", "bicycle", "taxi", "truck",
    "road", "street", "bridge", "park", "zoo", "farm", "school", "class", "classroom", "library", "shop",
    "store", "market", "bank", "hospital", "hotel", "office", "factory", "station", "airport", "city",
    "town", "village", "country", "east", "west", "south", "north", "left", "right", "up", "down", "back",
    "front", "top", "bottom", "inside", "outside", "near", "far", "beside", "between", "behind", "under",
    "head", "hair", "face", "eye", "eyes", "ear", "ears", "nose", "mouth", "lip", "lips", "tooth", "teeth",
    "tongue", "neck", "shoulder", "arm", "arms", "hand", "hands", "finger", "leg", "legs", "knee", "foot",
    "feet", "toe", "heart", "blood", "bone", "skin", "body", "voice", "tear", "tears", "smile",
    "red", "blue", "green", "yellow", "black", "white", "brown", "pink", "purple", "gray", "grey", "dark",
    "big", "large", "huge", "small", "tiny", "little", "tall", "short", "long", "wide", "fat", "thin",
    "heavy", "light", "thick", "deep", "high", "low", "round", "flat", "square", "full", "empty", "clean",
    "dirty", "dry", "wet", "hot", "warm", "cool", "cold", "soft", "hard", "sharp", "smooth", "sweet", "sour",
    "bitter", "salty", "good", "well", "great", "fine", "nice", "bad", "wrong", "true", "false", "real",
    "new", "old", "young", "fresh", "fast", "quick", "slow", "early", "late", "easy", "busy", "free",
    "rich", "poor", "safe", "loud", "quiet", "same", "different", "ready", "open", "closed", "alive", "dead",
    "happy", "glad", "sad", "angry", "mad", "afraid", "scared", "tired", "sleepy", "hungry", "thirsty",
    "sick", "ill", "hurt", "sorry", "kind", "cute", "pretty", "beautiful", "ugly", "funny", "clever", "smart",
    "brave", "shy", "lazy", "strong", "weak", "proud", "sure", "okay", "ok", "welcome", "please", "thank",
    "go", "come", "walk", "run", "jump", "fly", "swim", "climb", "sit", "stand", "lie", "fall", "drop",
    "stay", "stop", "wait", "hurry", "move", "turn", "leave", "enter", "return", "arrive", "reach", "follow",
    "eat", "drink", "cook", "taste", "bite", "wash", "clean", "sweep", "sleep", "wake", "rest", "live",
    "die", "born", "grow", "breathe", "cry", "laugh", "sing", "dance", "draw", "paint", "write", "read",
    "study", "learn", "teach", "know", "think", "feel", "want", "need", "like", "love", "hate", "hope",
    "wish", "try", "help", "save", "meet", "visit", "call", "ask", "answer", "say", "tell", "talk", "speak",
    "hear", "listen", "see", "look", "watch", "show", "find", "lose", "keep", "hold", "carry", "bring",
    "take", "get", "give", "send", "buy", "sell", "pay", "cost", "make", "build", "fix", "break", "cut",
    "hit", "kick", "push", "pull", "throw", "catch", "pick", "put", "set", "close", "shut", "wear", "use",
    "work", "play", "win", "start", "begin", "end", "finish", "change", "pass", "cross", "ride", "drive",
    "count", "spell", "forget", "remember", "check", "smile", "nod", "wave", "knock", "burn", "shine",
    "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
    "eleven", "twelve", "twenty", "thirty", "hundred", "thousand", "million", "first", "second", "third",
    "half", "name", "age", "job", "game", "song", "music", "movie", "film", "story", "dream", "party",
    "sport", "football", "basketball", "tennis", "ping-pong", "birthday", "holiday", "color", "colour",
    "number", "word", "question", "idea", "plan", "way", "place", "side", "part", "thing", "stuff", "line",
    "point", "circle", "weather", "health", "money", "price", "ticket", "news", "luck", "fun", "love",
    "life", "peace", "danger", "trouble", "secret", "wish", "hope", "fear", "pain", "smile", "hug", "kiss",
    "hello", "hi", "bye", "goodbye", "sorry", "excuse", "maybe", "perhaps", "really", "actually", "soon",
    "later", "together", "alone", "away", "off", "almost", "enough", "quite", "pretty", "able", "can",
    "should", "must", "will", "would", "could", "might", "may", "because", "if", "so", "but", "and", "or",
    "before", "after", "while", "until", "since", "about", "around", "against", "across", "along",
    "through", "without", "within", "during", "toward", "towards", "into", "onto", "over", "above", "below",
    "army", "dragon", "general", "earthquake", "matter", "self", "own", "myself", "yourself", "himself",
    "herself", "itself", "ourselves", "themselves", "everyone", "everybody", "someone", "somebody",
    "anyone", "anybody", "nobody", "nothing", "everything", "something", "anything", "whole", "entire",
    "direct", "directly", "full", "all", "everything",
}

# G2: Junior-high / CEFR A2 everyday core narrative vocabulary
G2_WORDS = {
    "ability", "abroad", "absent", "accept", "accident", "achieve", "act", "action", "active", "activity",
    "actor", "actress", "add", "address", "admire", "admit", "adult", "advantage", "advice", "advise",
    "afford", "agree", "agreement", "ahead", "aim", "allow", "although", "among", "amount", "amazed",
    "amazing", "ancient", "anger", "announce", "annoy", "anywhere", "appear", "area", "argue", "arm",
    "arrange", "art", "article", "artist", "asleep", "attention", "attract", "audience", "available",
    "avoid", "awake", "award", "awful", "background", "bakery", "balance", "balloon", "bamboo", "band",
    "bark", "base", "basic", "bat", "bath", "battle", "beat", "beauty", "become", "behavior", "behaviour",
    "belong", "belt", "bench", "benefit", "besides", "beyond", "bill", "birth", "bit", "blame", "blank",
    "blanket", "blind", "block", "blow", "board", "boil", "bone", "boot", "boots", "bored", "boring",
    "borrow", "boss", "bother", "bow", "branch", "brand", "brave", "breath", "breathe", "brick", "bright",
    "broad", "brush", "bubble", "bucket", "bullet", "bunch", "burn", "bury", "business", "butter", "button",
    "cage", "calendar", "calm", "camp", "cancel", "candle", "capital", "captain", "capture", "care",
    "career", "careful", "carefully", "careless", "carpet", "case", "cash", "castle", "cause", "cave",
    "ceiling", "celebrate", "cell", "center", "centre", "central", "century", "certain", "certainly",
    "chain", "chalk", "challenge", "champion", "chance", "chapter", "character", "charge", "charity",
    "charm", "chase", "chat", "cheap", "cheat", "cheek", "cheer", "cheerful", "cheese", "chef", "chest",
    "chin", "choice", "choose", "chop", "church", "cigarette", "cinema", "citizen", "civil", "clap", "clear",
    "clearly", "clerk", "clever", "click", "cliff", "climate", "clinic", "cloth", "clothing", "club",
    "clue", "coach", "coal", "coast", "coffee", "coin", "collar", "collect", "college", "comb", "combine",
    "comfort", "comfortable", "command", "comment", "common", "communicate", "community", "company",
    "compare", "compete", "complain", "complete", "completely", "concert", "condition", "confidence",
    "confident", "confuse", "confused", "connect", "consider", "contact", "contain", "content", "continue",
    "control", "convenient", "conversation", "copy", "corner", "correct", "cough", "courage", "course",
    "court", "cover", "coward", "crack", "crash", "crazy", "cream", "create", "crime", "criminal", "crop",
    "crowd", "crowded", "cruel", "culture", "curious", "curtain", "cushion", "custom", "customer", "cycle",
    "daily", "damage", "damp", "dangerous", "dare", "darkness", "date", "deaf", "deal", "dear", "death",
    "debate", "debt", "decade", "decide", "decision", "decorate", "decrease", "deed", "defeat", "defend",
    "degree", "delay", "delete", "delicious", "deliver", "demand", "department", "depend", "describe",
    "description", "desert", "design", "desire", "destroy", "detail", "develop", "diary", "dictionary",
    "difference", "difficult", "difficulty", "dig", "direction", "director", "disagree", "disappear",
    "disappointed", "discover", "discovery", "discuss", "discussion", "disease", "dish", "distance",
    "distant", "district", "divide", "double", "doubt", "dozen", "drag", "drama", "drawer", "drown",
    "drug", "drum", "due", "dull", "dumb", "dust", "duty", "eager", "earn", "earth", "earthquake", "easily",
    "eastern", "economy", "edge", "editor", "educate", "education", "effect", "effort", "either", "elder",
    "elderly", "elect", "electric", "electricity", "electronic", "else", "embarrassed", "emotion", "empire",
    "employ", "employee", "employer", "encourage", "enemy", "energy", "engine", "engineer", "enjoy",
    "enter", "entrance", "envelope", "environment", "equal", "equipment", "error", "escape", "especially",
    "essay", "even", "event", "ever", "exact", "exactly", "exam", "examine", "example", "excellent",
    "except", "exchange", "excite", "excited", "exciting", "excuse", "exercise", "exist", "exit", "expect",
    "expensive", "experience", "expert", "explain", "explanation", "explode", "explore", "express",
    "expression", "extra", "extremely", "factory", "fail", "failure", "fair", "fairy", "faith", "familiar",
    "famous", "fan", "fancy", "farther", "fashion", "fault", "favor", "favour", "favorite", "fearful",
    "feather", "feature", "feed", "feeling", "fellow", "female", "fence", "festival", "fever", "field",
    "fierce", "fight", "figure", "fill", "final", "finally", "finger", "firm", "fit", "fix", "flag",
    "flame", "flash", "flight", "float", "flood", "flour", "flow", "flu", "fluent", "focus", "fog", "foggy",
    "fold", "folk", "fond", "fool", "foolish", "force", "foreign", "foreigner", "forever", "forgive",
    "form", "formal", "former", "fortune", "forward", "fountain", "frame", "frank", "freedom", "freeze",
    "frequently", "friendship", "frighten", "frightened", "frown", "fry", "fuel", "furniture", "further",
    "future", "gain", "garage", "garbage", "gas", "gate", "gather", "gender", "general", "generally",
    "generation", "generous", "gentle", "gentleman", "gently", "geography", "gesture", "ghost", "giant",
    "glare", "glide", "glove", "gloves", "glue", "goal", "goat", "god", "goods", "govern", "government",
    "grade", "gradually", "grain", "grammar", "grand", "grateful", "grave", "greed", "greedy", "greet",
    "greeting", "grief", "grin", "grip", "grocery", "ground", "group", "guard", "guess", "guest", "guide",
    "guilty", "guitar", "gun", "habit", "hall", "hallway", "hammer", "handle", "handsome", "hang", "happen",
    "harbor", "hardly", "harm", "harmful", "harvest", "haste", "hatred", "heal", "health", "healthy",
    "heap", "heat", "heaven", "height", "helpful", "helpless", "hero", "hide", "highway", "hire", "history",
    "hole", "honest", "honey", "honor", "honour", "hook", "horrible", "horror", "host", "however", "hug",
    "human", "humble", "humor", "humour", "hunt", "hunter", "hurriedly", "hurt", "hut", "ignore", "image",
    "imagine", "immediately", "importance", "important", "impossible", "impress", "improve", "inch",
    "include", "income", "increase", "indeed", "independent", "industry", "influence", "inform",
    "information", "ink", "inn", "inner", "innocent", "insect", "inside", "insist", "instead", "instrument",
    "intelligent", "intend", "interest", "interested", "interesting", "international", "internet",
    "interview", "introduce", "invent", "invention", "invite", "iron", "island", "issue", "item", "jail",
    "jar", "jaw", "jealous", "jeans", "jelly", "jewelry", "join", "joke", "journey", "joy", "judge",
    "judgment", "jungle", "junior", "justice", "keen", "keyboard", "kindness", "kingdom", "kneel", "knock",
    "knot", "knowledge", "lab", "labor", "lack", "ladder", "lady", "lamb", "lane", "language", "lantern",
    "lap", "last", "lately", "law", "lawyer", "lay", "lead", "leader", "lean", "leather", "lecture", "legal",
    "lend", "length", "less", "lesson", "level", "lid", "lie", "lift", "lightning", "likely", "limit",
    "link", "liquid", "list", "load", "loan", "local", "lonely", "loose", "lord", "loss", "loyal", "lucky",
    "luggage", "lung", "machine", "madam", "magazine", "magic", "mail", "main", "mainly", "major", "male",
    "manage", "manager", "manner", "mark", "marry", "mask", "mass", "master", "match", "material", "math",
    "matter", "mayor", "mean", "meaning", "means", "meanwhile", "measure", "medical", "medicine", "medium",
    "melt", "member", "memory", "mend", "mental", "mention", "menu", "merchant", "mercy", "merry", "mess",
    "message", "metal", "method", "midnight", "mile", "military", "mind", "mine", "minister", "minor",
    "mist", "mistake", "mix", "mixture", "mobile", "model", "modern", "moment", "monitor", "mood",
    "moonlight", "moral", "mostly", "motion", "motor", "mount", "mourn", "movement", "museum", "musician",
    "mystery", "nail", "narrow", "nation", "national", "native", "natural", "nature", "nearly", "neat",
    "necessary", "needle", "neighbor", "neighbour", "neither", "nephew", "nerve", "nervous", "nest", "net",
    "network", "newspaper", "niece", "noble", "nobody", "nod", "noise", "noisy", "none", "normal", "note",
    "notebook", "nothing", "notice", "novel", "nowadays", "nurse", "nut", "obey", "object", "observe",
    "obvious", "obviously", "ocean", "offer", "officer", "official", "once", "onto", "operate", "opinion",
    "opportunity", "opposite", "order", "ordinary", "organize", "origin", "original", "ours", "outline",
    "output", "outside", "oven", "owe", "owner", "pack", "package", "packet", "painful", "pair", "palace",
    "pale", "palm", "pan", "panic", "paragraph", "parcel", "pardon", "park", "particular", "partner",
    "party", "passage", "passenger", "passport", "past", "path", "patience", "patient", "pattern", "pause",
    "peaceful", "pearl", "peasant", "pencil", "penny", "pepper", "percent", "perfect", "perform", "period",
    "permit", "personal", "persuade", "petrol", "phrase", "physical", "piano", "picnic", "piece", "pile",
    "pill", "pillow", "pilot", "pin", "pipe", "pity", "plain", "planet", "plant", "platform", "player",
    "pleasant", "pleasure", "plenty", "plus", "poem", "poet", "poison", "polite", "pollute", "pollution",
    "pond", "pool", "popular", "population", "porridge", "port", "position", "possible", "possibly", "post",
    "pot", "pour", "powder", "power", "powerful", "practical", "practice", "praise", "pray", "prayer",
    "precious", "prefer", "prepare", "present", "president", "press", "pressure", "pretend", "prevent",
    "pride", "primary", "print", "prison", "prisoner", "private", "prize", "probably", "problem", "process",
    "produce", "product", "professor", "profit", "program", "progress", "project", "promise", "pronounce",
    "proper", "property", "protect", "prove", "provide", "public", "publish", "punish", "pupil", "pure",
    "purpose", "purse", "puzzle", "quality", "quantity", "quarrel", "quarter", "quietly", "quit", "quite",
    "race", "radio", "rail", "railway", "raincoat", "rainwater", "raise", "range", "rapid", "rapidly",
    "rare", "rate", "rather", "raw", "ray", "react", "realize", "reason", "reasonable", "receive", "recent",
    "recently", "recognize", "record", "recover", "recycle", "reduce", "refuse", "region", "regret",
    "regular", "reject", "relation", "relative", "relax", "release", "relief", "relieve", "remain",
    "remark", "remind", "remote", "remove", "rent", "repair", "repeat", "replace", "reply", "report",
    "request", "require", "rescue", "research", "respect", "respond", "response", "responsible", "rest",
    "restaurant", "result", "retell", "return", "review", "reward", "ribbon", "riddle", "rise", "risk",
    "role", "roll", "root", "rope", "rose", "rough", "route", "row", "rub", "rubbish", "rude", "ruin",
    "rule", "ruler", "rush", "rust", "rusty", "safety", "sail", "sailor", "salad", "salary", "sale",
    "salon", "sample", "sand", "sandwich", "satisfy", "satisfied", "saucer", "sausage", "scale", "scare",
    "scarf", "scene", "schedule", "science", "scientist", "scissors", "scold", "score", "scratch", "scream",
    "screen", "seal", "search", "season", "seat", "secret", "secretary", "section", "seek", "seem", "seldom",
    "select", "sense", "sentence", "separate", "serious", "seriously", "servant", "serve", "service",
    "several", "severe", "sew", "shade", "shadow", "shake", "shall", "shallow", "shame", "shape", "share",
    "shave", "sheet", "shelf", "shell", "shelter", "shine", "shock", "shocked", "shoot", "shore", "shoulder",
    "shout", "shower", "shrink", "shut", "shy", "sick", "sigh", "sight", "sign", "signal", "silence",
    "silent", "silently", "silk", "silly", "similar", "simple", "simply", "since", "single", "sink", "site",
    "situation", "size", "skate", "skill", "skin", "skirt", "sleeve", "slice", "slide", "slight", "slightly",
    "slim", "slip", "slope", "slowly", "smell", "smoke", "smooth", "snake", "snatch", "sneeze", "soccer",
    "social", "society", "sofa", "soil", "soldier", "solid", "solve", "somehow", "somewhat", "sort", "soul",
    "sound", "source", "southern", "space", "spare", "speech", "speed", "spend", "spill", "spirit", "spite",
    "spoil", "spread", "square", "stable", "stage", "stair", "staircase", "stamp", "standard", "stare",
    "state", "statement", "station", "statue", "steal", "steam", "steel", "steep", "step", "stick", "stiff",
    "stomach", "storm", "straight", "strange", "stranger", "straw", "stream", "strength", "stress",
    "stretch", "strict", "strike", "string", "stripe", "stroke", "structure", "struggle", "stuck", "studio",
    "stuff", "stupid", "style", "subject", "succeed", "success", "successful", "such", "suck", "sudden",
    "suddenly", "suffer", "suggest", "suggestion", "suit", "suitable", "suitcase", "sum", "summary", "supply",
    "support", "suppose", "surface", "surprise", "surprised", "surround", "survive", "suspect", "swallow",
    "sweat", "sweater", "sweep", "swell", "swing", "switch", "symbol", "system", "tail", "talent", "tap",
    "tape", "target", "task", "taxi", "tear", "technique", "technology", "teenager", "telephone", "tell",
    "temper", "temperature", "temple", "tend", "tent", "term", "terrible", "test", "text", "theater",
    "theatre", "theft", "theme", "theory", "therefore", "thick", "thief", "thirst", "thirsty", "thorough",
    "though", "thought", "thread", "threat", "throat", "through", "throughout", "thunder", "thus", "ticket",
    "tide", "tidy", "tie", "tight", "till", "timber", "tiny", "tip", "title", "tobacco", "toilet", "tone",
    "tool", "toothache", "topic", "total", "totally", "touch", "tough", "tour", "tourist", "towel", "tower",
    "trace", "track", "trade", "tradition", "traditional", "traffic", "trail", "train", "training", "translate",
    "transport", "trap", "trash", "travel", "tray", "treasure", "treat", "treatment", "tremble", "trick",
    "trip", "troop", "trouble", "truck", "trunk", "trust", "truth", "tube", "tunnel", "turkey", "twice",
    "twin", "twist", "type", "typical", "ugly", "unable", "uncomfortable", "underground", "understand",
    "unfair", "unfortunately", "unhappy", "uniform", "union", "unit", "unite", "universe", "university",
    "unless", "unlike", "unlucky", "unusual", "upon", "upper", "upset", "upstairs", "urgent", "useful",
    "useless", "usual", "usually", "vacation", "valley", "valuable", "value", "variety", "various", "vast",
    "vehicle", "verb", "version", "victory", "video", "view", "violate", "violence", "violin", "virtue",
    "virus", "visible", "visitor", "vocabulary", "volleyball", "vote", "voyage", "wage", "waist", "wake",
    "wander", "wardrobe", "warmth", "warn", "warning", "waste", "wave", "wealth", "wealthy", "weapon",
    "website", "wedding", "weekday", "weekend", "weigh", "weight", "western", "whale", "wheat", "wheel",
    "whenever", "whether", "whisper", "whistle", "whom", "whose", "wicked", "widely", "wild", "willing",
    "wipe", "wire", "wisdom", "wise", "within", "wonder", "wonderful", "wooden", "wool", "workshop", "worm",
    "worried", "worry", "worse", "worst", "worth", "wound", "wounded", "wrap", "wrist", "writer", "wrong",
    "yard", "yawn", "yell", "youth", "zone",
}

# G6: Rare / specialized / C2 / hard-domain terms (always stay unmuted even for CET-6 users)
G6_SUBSTRINGS = (
    "antimatter", "singularity", "pulsar", "quasar", "supernova", "exoplanet", "terraforming", "dyson",
    "cryosleep", "cryopod", "wormhole", "multiverse", "photonic", "entropy", "thermodynamics", "superconductor",
    "nanowire", "vector foil", "wallbreaker", "wallfacer", "nascent soul", "dantian", "tribulation",
    "meridian", "cultivation", "immortal", "netherworld", "reincarnation", "cauldron", "acupoint", "alchemy",
    "heretic", "necromancer", "backpressure", "idempotent", "semaphore", "mutex", "deadlock", "canary release",
    "blue-green", "flame graph", "telemetry", "postmortem", "polymorphism", "encapsulation", "coroutine",
    "pub-sub", "quorum", "consensus algorithm", "bloom filter", "ring buffer", "zero-copy", "simd",
    "branch prediction", "write-ahead log", "compaction", "provisioning", "multi-tenant", "hyperparameter",
    "quantization", "distillation", "tokenizer", "embedding", "hallucination", "ransomware", "penetration test",
    "zero trust", "nondisclosure", "autopsy", "forensic", "prosecutor", "plaintiff", "guillotine", "eunuch",
    "concubine", "chancellor", "magistrate", "sovereignty", "ideology", "propaganda", "existentialism",
    "nihilism", "dystopia", "utopia", "topology", "axiom", "anesthesia", "chromosome", "mycelium",
    "symbiosis", "dopamine", "adrenaline", "synapse", "sextant", "obsidian", "lacquerware", "brocade",
    "sonnet", "obelisk", "cataclysm", "apocalypse", "labyrinth", "refraction", "diffraction", "capacitor",
    "gyroscope", "insulator", "faster-than-light", "carbon-based", "silicon-based", "pocket universe",
    "event horizon", "gravitational wave", "neural interface", "plasma", "isotope", "reconnaissance",
    "decipher", "cipher", "annihilate", "daemon", "bytecode", "linker", "cohort", "flaky test", "throttling",
    "escrow", "severance", "micro-service", "microservice", "monolith", "serverless", "service mesh",
    "egress", "ingress", "failover", "circuit breaker", "dead-letter", "eviction policy", "full table scan",
    "query plan", "race condition", "distributed tracing", "runbook", "deprecation", "maintainability",
    "modularity", "cohesion", "coupling", "bytecode", "watchdog", "backoff", "prefix tree", "tail latency",
    "tectonic", "amino acid", "marrow", "tendon", "ligament", "artery", "vein", "epiphany", "seclusion",
    "monastery", "pilgrimage", "oracle", "paradox", "dialectic", "chronicle", "inkstone", "halberd",
    "catapult", "chariot", "granary", "imperial edict", "imperial seal", "tribute", "tariff", "derivative",
    "monopoly", "statute", "alibi", "antidote", "venom",
)

G5_WORDS = {
    "ambiguous", "bleak", "bureaucratic", "chronological", "coherent", "compelling", "comprehensive",
    "concede", "concise", "condemn", "confine", "confront", "conscience", "consensus", "contemplate",
    "contemporary", "contempt", "contradict", "controversy", "converge", "conviction", "corrupt", "cynical",
    "deduce", "deficient", "defy", "degrade", "delicate", "delinquent", "depict", "deplete", "deprive",
    "desolate", "despise", "detach", "deteriorate", "deviate", "devise", "devote", "dignity", "dilemma",
    "diminish", "diplomatic", "discreet", "discriminate", "disguise", "dismal", "dismiss", "disperse",
    "displace", "dispose", "dispute", "disrupt", "dissent", "dissolve", "distort", "distract", "distress",
    "diverse", "divine", "doctrine", "dominant", "drastic", "dreadful", "dreary", "dubious", "eccentric",
    "eclipse", "elaborate", "eloquent", "elusive", "embark", "embrace", "emerge", "eminent", "enact",
    "encompass", "endeavor", "enforce", "enhance", "enlighten", "enrich", "ensue", "entail", "entitle",
    "entity", "envy", "episode", "erode", "erratic", "escalate", "essence", "eternal", "ethical", "evade",
    "evolve", "evoke", "exceed", "excessive", "exclude", "execute", "exempt", "exert", "exile", "exotic",
    "expedition", "expel", "explicit", "exploit", "exquisite", "extinct", "extract", "extravagant",
    "fabricate", "facilitate", "faction", "faculty", "fallacy", "fanatic", "fatal", "fatigue", "feasible",
    "feeble", "ferry", "fertile", "finite", "flaw", "flourish", "fluctuate", "forbid", "forecast", "forge",
    "formidable", "forsake", "foster", "fragile", "frantic", "fraud", "frenzy", "fringe", "frustrate",
    "fulfill", "fumble", "furious", "futile", "grim", "gloomy", "groan", "grudge", "haggard", "haughty",
    "hazard", "heir", "hostile", "humiliate", "hypocrite", "illusion", "imminent", "impartial", "impair",
    "imperative", "implicate", "implicit", "impose", "impulsive", "incentive", "incline", "indignant",
    "indispensable", "induce", "inevitable", "inferior", "infinite", "inflict", "ingenious", "inherent",
    "inhibit", "initiate", "insight", "inspect", "intact", "integrity", "interim", "intricate", "intrigue",
    "intuition", "invade", "invalid", "invoke", "irony", "irrational", "irritable", "jeopardy", "juvenile",
    "lament", "languish", "latent", "lavish", "legacy", "legitimate", "lenient", "lethal", "liable",
    "linger", "literal", "lofty", "lucid", "lurk", "magnificent", "malice", "manifest", "manipulate",
    "marginal", "marvel", "mediocre", "melancholy", "menace", "merit", "meticulous", "mingle", "minimal",
    "miserable", "mislead", "mock", "moderate", "monotonous", "morbid", "mortal", "multitude", "murmur",
    "mutual", "naive", "negligible", "notorious", "nuance", "nurture", "oath", "oblige", "obscure",
    "obsess", "obsolete", "obstinate", "offend", "ominous", "opaque", "oppression", "optimum", "ornate",
    "orthodox", "outburst", "outlaw", "outlook", "outrage", "overflow", "overhear", "overturn", "overwhelm",
    "pact", "paralyze", "pathetic", "patron", "peculiar", "pending", "penetrate", "pensive", "perish",
    "perpetual", "perplex", "persecute", "persist", "perturb", "pervade", "pessimistic", "petty", "pierce",
    "plague", "plead", "pledge", "plight", "plunge", "poise", "ponder", "portal", "pose", "potent",
    "pragmatic", "precarious", "precede", "preclude", "predominant", "preliminary", "premise", "prestige",
    "presume", "prevail", "primitive", "prior", "privilege", "probe", "proclaim", "procure", "prodigy",
    "profound", "prolong", "prone", "propaganda", "propel", "prophecy", "prosecute", "prosper", "provoke",
    "prudence", "prudent", "quell", "quiver", "radiant", "rage", "rally", "ramble", "ransom", "rash",
    "ravage", "realm", "reap", "rebel", "rebuke", "reckless", "reclaim", "reconcile", "redeem", "refine",
    "refute", "reign", "rejoice", "relent", "reluctant", "remorse", "render", "renounce", "reproach",
    "repulse", "resent", "reside", "resolute", "resonance", "restore", "restraint", "retaliate", "retort",
    "revel", "revenge", "revere", "revert", "revolt", "rhetoric", "rigorous", "riot", "ritual", "roam",
    "robust", "ruthless", "sabotage", "sacred", "sanctuary", "sarcastic", "savage", "scarcity", "scheme",
    "scoff", "scorn", "scramble", "scrutinize", "seize", "sensation", "sentiment", "serene", "sever",
    "shabby", "shatter", "shimmer", "shiver", "shrewd", "shrine", "shroud", "shrug", "shudder", "siege",
    "sinister", "skeptical", "slaughter", "slender", "slumber", "smolder", "smuggle", "sneer", "sob",
    "solace", "solemn", "solitary", "soothe", "sorrow", "sovereign", "spacious", "sparkle", "specimen",
    "spectacle", "speculate", "splendid", "spouse", "squander", "stagger", "stagnant", "stalemate",
    "stammer", "stark", "startle", "statute", "steadfast", "stealth", "stern", "stifle", "stigma",
    "stipulate", "stoic", "strangle", "stray", "stride", "strife", "strive", "stun", "subdue", "submerge",
    "submit", "subordinate", "subsequent", "subside", "subsidy", "subtle", "subvert", "succumb", "sullen",
    "summit", "summon", "superficial", "superstition", "suppress", "surge", "surpass", "surrender",
    "susceptible", "suspense", "sustain", "sway", "tact", "taint", "tangible", "taunt", "tedious",
    "tempest", "temporal", "tenacious", "tentative", "terminate", "terrain", "testimony", "thwart",
    "timid", "token", "tolerate", "torment", "torrent", "torture", "toxic", "trait", "traitor", "tramp",
    "tranquil", "transcend", "transient", "transparent", "treason", "treaty", "treachery", "tremendous",
    "trench", "tribute", "trivial", "truce", "turmoil", "twilight", "tyrant", "ultimate", "unanimous",
    "uncanny", "undergo", "undermine", "unfold", "unify", "unleash", "unravel", "unveil", "uphold", "upright",
    "utmost", "utter", "vacant", "vague", "vain", "valiant", "vanish", "vanity", "veil", "venerable",
    "vengeance", "venture", "verdict", "verge", "verify", "versatile", "veteran", "vex", "vibrant",
    "vicious", "vigilant", "vigor", "vile", "vindicate", "vital", "vivid", "void", "volatile", "vow",
    "vulnerable", "wail", "wane", "ward", "wary", "weary", "weep", "whim", "wholesome", "wield", "wince",
    "wither", "wretched", "yearn", "zeal", "zenith",
}

def classify_tier(en: str, level: int, domain: str, pack_id: str) -> int:
    """Deterministic pedagogical 6-tier classifier (G1..G6)."""
    low = en.lower().strip()
    clean = re.sub(r"[^a-z0-9\s-]", "", low).strip()
    tokens = [t for t in re.split(r"[\s-]+", clean) if t]

    # 1. Explicit hard-domain / C2 specialized terms -> G6
    if any(sub in low for sub in G6_SUBSTRINGS):
        return 6
    if pack_id in ("office-tech", "novel-genre") and level >= 4:
        return 6

    # 2. Single-word checks
    if len(tokens) == 1:
        w = tokens[0]
        if w in G1_WORDS and pack_id != "office-tech":
            return 1
        if w in G2_WORDS and level <= 2 and pack_id != "office-tech":
            return 2
        if w in G5_WORDS:
            return 5 if level <= 3 else 6
        if pack_id == "office-tech":
            return {1: 3, 2: 4, 3: 5, 4: 6}[level]
        if pack_id == "novel-genre":
            if level == 1:
                return 2
            if level == 2:
                return 4
            if level == 3:
                return 5
            return 6
        # General core packs
        if w in G2_WORDS:
            return 2
        if level == 1:
            return 3 if len(w) >= 8 else 2
        if level == 2:
            return 4 if len(w) >= 8 else 3
        if level == 3:
            return 5 if len(w) >= 9 else 4
        return 5

    # 3. Multi-word phrases & sentences
    if all(t in G1_WORDS for t in tokens) and len(tokens) <= 2 and pack_id not in ("office-tech", "novel-genre"):
        return 1
    if all(t in G1_WORDS or t in G2_WORDS for t in tokens) and len(tokens) <= 3 and level <= 2 and pack_id != "office-tech":
        return 2
    if any(t in G5_WORDS for t in tokens):
        return 5 if level <= 3 else 6
    if pack_id == "office-tech":
        return {1: 3, 2: 4, 3: 5, 4: 6}[level]
    if pack_id == "novel-genre":
        return {1: 3, 2: 4, 3: 5, 4: 6}[level]
    return {1: 3, 2: 3, 3: 4, 4: 5}[level]


def has_iso_control(text: str) -> bool:
    return any(ord(ch) < 32 or 0x7F <= ord(ch) <= 0x9F for ch in text)


def read_curated_source() -> str:
    if CURATED_KT.exists():
        return CURATED_KT.read_text(encoding="utf-8")
    return subprocess.check_output(
        ["git", "show", "r15-swarm:app/src/main/java/io/legado/app/mixread/CuratedWords.kt"],
        cwd=ROOT,
        text=True,
        encoding="utf-8",
    )


def load_legacy_inventory() -> tuple[list[dict], set[str], set[str], dict[str, int]]:
    src = read_curated_source()
    q = r'"((?:[^"\\]|\\.)*)"'

    def unq(s: str) -> str:
        return json.loads('"' + s + '"')

    # Keep CuratedWords.defaultTiers as authoritative for the 153 curated IDs
    curated_default_tiers = {
        k: int(v) for k, v in re.findall(r'"([a-z0-9-]+)"\s+to\s+([1-6])', src)
    }

    records: list[dict] = []
    for m in re.finditer(
        r"(?m)^\s*(noun|item|modifier|quality|manner|past)\(\s*"
        + q + r"\s*,\s*" + q + r"\s*,\s*" + q + r"\s*,\s*" + q,
        src,
    ):
        fn = m.group(1)
        lid, zh, en, ipa = unq(m.group(2)), unq(m.group(3)), unq(m.group(4)), unq(m.group(5))
        lv = {"noun": 1, "modifier": 1, "item": 2, "quality": 2, "manner": 2, "past": 3}[fn]
        pos = {"noun": "n.", "modifier": "adj.", "item": "名词短语", "quality": "adj.", "manner": "adv.", "past": "短语"}[fn]
        tier = curated_default_tiers.get(lid) or classify_tier(en, lv, "general", "core-novel")
        records.append({
            "id": lid, "zh": zh, "en": en, "ipa": ipa, "pos": pos, "meaning": zh,
            "level": lv, "tier": tier, "pack": "core-novel",
            "context": "completed-action" if fn == "past" else "word-boundary",
        })

    # Support both v2 `entry(...)` and legacy `Word(...)`
    for pattern in (
        r"(?m)^\s*entry\(\s*" + q + r"\s*,\s*" + q + r"\s*,\s*" + q + r"\s*,\s*" + q
        + r"\s*,\s*" + q + r"\s*,\s*" + q + r"\s*,\s*(\d+)\s*,\s*" + q + r"(?:\s*,[^)]*)?\)",
        r"Word\(\s*" + q + r"\s*,\s*" + q + r"\s*,\s*" + q + r"\s*,\s*" + q
        + r"\s*,\s*" + q + r"\s*,\s*" + q + r"\s*,\s*(\d+)\s*,\s*" + q + r"\s*\)",
    ):
        for m in re.finditer(pattern, src):
            lid, zh, en, pos, meaning, ipa, lv, dom = (
                unq(m.group(1)), unq(m.group(2)), unq(m.group(3)), unq(m.group(4)),
                unq(m.group(5)), unq(m.group(6)), int(m.group(7)), unq(m.group(8)),
            )
            pack_bucket = "technical" if dom == "technical" else "core-novel"
            tier = curated_default_tiers.get(lid) or classify_tier(en, lv, dom, pack_bucket)
            records.append({
                "id": lid, "zh": zh, "en": en, "pos": pos, "meaning": meaning, "ipa": ipa,
                "level": lv, "tier": tier, "pack": pack_bucket, "context": "word-boundary",
            })

    for fn in LEGACY_FILES:
        data = json.loads((OUT_DIR / fn).read_text(encoding="utf-8"))
        for pk in data:
            bkt = pk["id"] if pk["id"] in ("novel-daily", "exam-practice") else "core-novel"
            dom = pk.get("domain", "general")
            for e in pk["entries"]:
                full_id = f"{pk['id']}:{e['id']}"
                tier = classify_tier(e["target"], e["level"], dom, bkt)
                rec = {
                    "id": full_id, "zh": e["source"], "en": e["target"],
                    "ipa": e.get("phonetic", ""), "pos": e["partOfSpeech"],
                    "meaning": e["meaning"], "level": e["level"], "tier": tier,
                    "pack": bkt, "context": e["context"],
                }
                if e.get("before"):
                    rec["before"] = e["before"]
                if e.get("after"):
                    rec["after"] = e["after"]
                records.append(rec)

    ids = {r["id"] for r in records}
    zhs = {r["zh"] for r in records}
    if len(records) != 267 or len(ids) != 267:
        raise ValueError(f"Expected 267 unique legacy IDs, found records={len(records)}, unique={len(ids)}")
    tier_map = {r["id"]: r["tier"] for r in sorted(records, key=lambda x: x["id"])}
    return records, ids, zhs, tier_map


def parse_args_field(args: str, context: str, where: str) -> dict:
    if not args.strip():
        return {}
    result: dict[str, list[str]] = {}
    for segment in args.split("|"):
        segment = segment.strip()
        if not segment:
            continue
        if "=" not in segment:
            raise ValueError(f"{where}: invalid args segment {segment!r}")
        key, raw_vals = segment.split("=", 1)
        key = key.strip()
        vals = [v.strip() for v in raw_vals.split(",") if v.strip()]
        mapped = {"bb": "blockBefore", "ba": "blockAfter", "b": "before", "a": "after"}.get(key)
        if not mapped:
            raise ValueError(f"{where}: unknown args key {key!r}")
        if not vals:
            continue
        if any(len(v) > 20 or has_iso_control(v) for v in vals):
            raise ValueError(f"{where}: invalid anchor value in {vals!r}")
        result[mapped] = vals

    if context == "word-boundary":
        if any(k in result for k in ("before", "after")):
            raise ValueError(f"{where}: word-boundary cannot use before/after")
    elif context == "anchored":
        if any(k in result for k in ("blockBefore", "blockAfter")):
            raise ValueError(f"{where}: anchored cannot use blockBefore/blockAfter")
        for req in ("before", "after"):
            if not (1 <= len(result.get(req, [])) <= 16):
                raise ValueError(f"{where}: anchored requires 1..16 {req} anchors")
    elif context == "completed-action":
        if result:
            raise ValueError(f"{where}: completed-action cannot carry args")
    return result


def parse_tsv(path: Path, domain: str, pack_id: str) -> list[dict]:
    entries: list[dict] = []
    for lineno, raw_line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
        line = raw_line.strip("\r\n")
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        cols = line.split("\t")
        if not (7 <= len(cols) <= 9):
            raise ValueError(f"{path.name}:{lineno}: expected 7..9 tab-separated columns, got {len(cols)}: {line!r}")
        while len(cols) < 9:
            cols.append("")
        eid, source, target, lv_str, pos, meaning, phonetic, context, args = [c.strip() for c in cols]
        meaning = meaning or source
        context = context or "word-boundary"
        where = f"{path.name}:{lineno} ({eid})"

        if not ID_PATTERN.match(eid):
            raise ValueError(f"{where}: invalid ID")
        level = int(lv_str)
        if level not in (1, 2, 3, 4):
            raise ValueError(f"{where}: level {level} out of 1..4")
        if pos not in ALLOWED_POS:
            raise ValueError(f"{where}: unexpected POS {pos!r}")
        if context not in ALLOWED_CONTEXTS:
            raise ValueError(f"{where}: unsupported context {context!r}")
        if context == "completed-action" and (level < 3 or pos != "短语"):
            raise ValueError(f"{where}: completed-action requires level>=3 and pos='短语'")
        for field_name, value in [("source", source), ("target", target), ("meaning", meaning), ("pos", pos)]:
            if not (1 <= len(value) <= 80) or value != value.strip() or has_iso_control(value):
                raise ValueError(f"{where}: invalid {field_name}={value!r}")
        if not phonetic or len(phonetic) > 80 or has_iso_control(phonetic):
            raise ValueError(f"{where}: phonetic must be non-blank <=80 chars, got {phonetic!r}")
        if not (phonetic.startswith("/") and phonetic.endswith("/") and len(phonetic) >= 3):
            raise ValueError(f"{where}: phonetic must be wrapped in /.../, got {phonetic!r}")

        tier = classify_tier(target, level, domain, pack_id)
        if tier not in (1, 2, 3, 4, 5, 6):
            raise ValueError(f"{where}: invalid tier {tier}")

        # Compact schema v2 JSON: omit redundant meaning==source and default context=="word-boundary"
        # (MixReadLexicon.decode defaults both cleanly).
        obj: dict = {
            "id": eid,
            "source": source,
            "target": target,
            "level": level,
            "tier": tier,
            "partOfSpeech": pos,
            "phonetic": phonetic,
        }
        if meaning != source:
            obj["meaning"] = meaning
        if context != "word-boundary":
            obj["context"] = context
        obj.update(parse_args_field(args, context, where))
        entries.append(obj)
    return entries


def gzip_deterministic(raw: bytes) -> bytes:
    buf = io.BytesIO()
    with gzip.GzipFile(filename="", mode="wb", fileobj=buf, compresslevel=9, mtime=0) as gz:
        gz.write(raw)
    return buf.getvalue()


def coverage_report(legacy: list[dict], by_pack: dict[str, list[dict]]) -> None:
    def scan(label: str, text: str, cjk_len: int, rows: list[tuple[str, str]]) -> None:
        hits = 0
        matched_chars = 0
        uniq = 0
        for _, zh in rows:
            c = text.count(zh)
            if c > 0:
                hits += c
                matched_chars += c * len(zh)
                uniq += 1
        per_1k = hits * 1000.0 / cjk_len if cjk_len else 0.0
        pct = matched_chars * 100.0 / cjk_len if cjk_len else 0.0
        print(f"  {label:30s}: uniq={uniq:4d}  hits={hits:6d}  ({per_1k:5.1f}/1k CJK, ~{pct:5.2f}% chars)")

    texts: dict[str, str] = {}
    if REAL_NOVEL_DIR.is_dir():
        chapters = sorted(REAL_NOVEL_DIR.rglob("*.nb"))
        if chapters:
            texts[f"real_novel_{len(chapters)}ch"] = "\n".join(
                p.read_text(encoding="utf-8", errors="ignore") for p in chapters
            )
    guxiang = ASSETS_DIR / "guxiang.txt"
    if guxiang.exists():
        texts["guxiang"] = guxiang.read_text(encoding="utf-8")
    for cls in ("honglou", "sanguo", "xiyou"):
        cdir = ASSETS_DIR / "classics" / cls
        if cdir.is_dir():
            chs = sorted(cdir.glob("*.txt"))[:10]
            if chs:
                texts[f"{cls}_ch1-{len(chs)}"] = "\n".join(p.read_text(encoding="utf-8") for p in chs)

    legacy_core = [(r["id"], r["zh"]) for r in legacy if r["pack"] == "core-novel"]
    legacy_all = [(r["id"], r["zh"]) for r in legacy]
    core_ext = [(e["id"], e["source"]) for e in by_pack.get("novel-core-ext", [])]
    genre_ext = [(e["id"], e["source"]) for e in by_pack.get("novel-genre", [])]
    office_ext = [(e["id"], e["source"]) for e in by_pack.get("office-tech", [])]
    core_all = legacy_core + core_ext
    core_g3p = [(r["id"], r["zh"]) for r in legacy if r["pack"] == "core-novel" and r["tier"] >= 3] + [
        (e["id"], e["source"]) for e in by_pack.get("novel-core-ext", []) if e["tier"] >= 3
    ]
    all_packs = legacy_all + core_ext + genre_ext + office_ext

    print("\nReal-text raw substring coverage (ignoring guards/quotes/spacing/cooldown):")
    for nm, txt in texts.items():
        cjk_len = sum(1 for ch in txt if "\u4e00" <= ch <= "\u9fff")
        print(f"[{nm}] ({len(txt):,} chars / {cjk_len:,} CJK)")
        scan("Legacy core-novel (all)", txt, cjk_len, legacy_core)
        scan("v2 core-novel (G1-G6)", txt, cjk_len, core_all)
        scan("v2 core-novel (G3-G6 muted)", txt, cjk_len, core_g3p)
        scan("v2 ALL packs (G1-G6)", txt, cjk_len, all_packs)


def main() -> int:
    check_only = "--check-only" in sys.argv
    legacy, legacy_ids, legacy_zhs, tier_map = load_legacy_inventory()
    seen_full_ids = set(legacy_ids)
    seen_zhs: dict[str, str] = {}
    by_pack: dict[str, list[dict]] = collections.defaultdict(list)
    duplicates: list[str] = []

    total_raw = 0
    total_gz = 0
    shard_stats: list[dict] = []

    for spec in PACK_SPECS:
        pack_id = spec["id"]
        domain = spec["domain"]
        if not ID_PATTERN.match(pack_id):
            raise ValueError(f"Invalid pack ID: {pack_id}")
        entries: list[dict] = []
        for src_name in spec["sources"]:
            src_path = SRC_DIR / src_name
            if not src_path.exists():
                raise FileNotFoundError(f"Missing source TSV: {src_path}")
            for entry in parse_tsv(src_path, domain, pack_id):
                full_id = f"{pack_id}:{entry['id']}"
                zh = entry["source"]
                if full_id in seen_full_ids:
                    duplicates.append(f"DUP_ID {full_id} ({src_name})")
                    continue
                if zh in legacy_zhs:
                    duplicates.append(f"COLLIDES_LEGACY_ZH {full_id} zh={zh!r} ({src_name})")
                    continue
                if zh in seen_zhs:
                    duplicates.append(f"DUP_ZH {full_id} zh={zh!r} already in {seen_zhs[zh]} ({src_name})")
                    continue
                seen_full_ids.add(full_id)
                seen_zhs[zh] = full_id
                entries.append(entry)

        if not entries:
            raise ValueError(f"Shard {spec['out_file']} is empty")
        if len(entries) > MAX_ENTRIES_PER_SHARD:
            raise ValueError(f"Shard {spec['out_file']} has {len(entries)} entries > {MAX_ENTRIES_PER_SHARD}")

        by_pack[pack_id].extend(entries)

        doc = [{
            "schemaVersion": 2,
            "id": pack_id,
            "version": 1,
            "displayName": spec["displayName"],
            "description": spec["description"],
            "sourceLanguage": "zh",
            "targetLanguage": "en",
            "domain": domain,
            "tags": spec["tags"],
            "entries": entries,
        }]
        if not (BCP47_PATTERN.match("zh") and BCP47_PATTERN.match("en")):
            raise ValueError("Invalid BCP-47 tags")

        raw = json.dumps(doc, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        if len(raw) > MAX_UNCOMPRESSED_BYTES:
            raise ValueError(f"{spec['out_file']}: uncompressed JSON {len(raw)} B exceeds 1 MiB limit")
        gz = gzip_deterministic(raw)
        zip_on_gz = zlib.compress(gz, 9)
        total_raw += len(raw)
        total_gz += len(gz)

        if not check_only:
            (OUT_DIR / spec["out_file"]).write_bytes(gz)

        tier_dist = dict(sorted(collections.Counter(e["tier"] for e in entries).items()))
        lv_dist = dict(sorted(collections.Counter(e["level"] for e in entries).items()))
        shard_stats.append({
            "file": spec["out_file"], "packId": pack_id, "bundle": spec["bundle"],
            "count": len(entries), "raw": len(raw), "gz9": len(gz), "deflate_gz9": len(zip_on_gz),
            "tiers": tier_dist, "levels": lv_dist,
        })
        print(
            f"Shard {spec['out_file']:25s} ({pack_id:14s}, {spec['bundle']:8s}): "
            f"{len(entries):4d} entries | raw={len(raw):7,} B | gz9={len(gz):6,} B ({len(gz)/1024:5.1f} KB) "
            f"| deflate(gz9)={len(zip_on_gz):6,} B | tiers={tier_dist}"
        )

    if duplicates:
        print(f"\nFOUND {len(duplicates)} DUPLICATES / COLLISIONS:")
        for d in duplicates[:40]:
            print("  " + d)
        return 1

    # Write tier-map.json for ALL 267 legacy immutable IDs
    tier_map_raw = json.dumps(tier_map, ensure_ascii=False, separators=(",", ":"), sort_keys=True).encode("utf-8")
    tier_map_gz = gzip_deterministic(tier_map_raw)
    manifest_doc = {"manifestVersion": 1, "resources": MANIFEST_RESOURCES}
    manifest_raw = (json.dumps(manifest_doc, ensure_ascii=False, indent=2) + "\n").encode("utf-8")

    if not check_only:
        (OUT_DIR / "tier-map.json").write_bytes(tier_map_raw)
        (OUT_DIR / "manifest.json").write_bytes(manifest_raw)

    total_new = sum(len(v) for v in by_pack.values())
    grand_total = len(legacy) + total_new
    payload_with_sidecar = total_gz + len(tier_map_raw)
    payload_gz_with_sidecar_gz = total_gz + len(tier_map_gz)

    print(f"\ntier-map.json: {len(tier_map)} legacy IDs | raw={len(tier_map_raw):,} B | gz9={len(tier_map_gz):,} B")
    print(f"manifest.json: {len(MANIFEST_RESOURCES)} resources | raw={len(manifest_raw):,} B")
    print(f"SUMMARY: legacy={len(legacy)} | new={total_new} | GRAND TOTAL={grand_total} unique IDs")
    print(f"New .json.gz total: raw={total_raw:,} B | gz9={total_gz:,} B ({total_gz/1024:.1f} KB, {total_gz/total_new:.2f} B/entry)")
    print(f"New .json.gz + raw tier-map.json: {payload_with_sidecar:,} B ({payload_with_sidecar/1024:.1f} KB) / {TOTAL_NEW_GZ_BUDGET_BYTES/1024:.0f} KB budget")
    print(f"New .json.gz + gz9 tier-map.json: {payload_gz_with_sidecar_gz:,} B ({payload_gz_with_sidecar_gz/1024:.1f} KB)")

    if payload_with_sidecar > TOTAL_NEW_GZ_BUDGET_BYTES:
        print(f"ERROR: Exceeded {TOTAL_NEW_GZ_BUDGET_BYTES/1024:.0f} KB compressed budget!")
        return 2

    # Combined tier distribution & deterministic sample spot-check
    all_by_tier: dict[int, list[str]] = collections.defaultdict(list)
    for r in legacy:
        all_by_tier[r["tier"]].append(f"{r['zh']}->{r['en']}")
    for entries in by_pack.values():
        for e in entries:
            all_by_tier[e["tier"]].append(f"{e['source']}->{e['target']}")

    print("\nGrand total 6-tier distribution (G1..G6) + spot-check samples:")
    for t in range(1, 7):
        items = all_by_tier[t]
        step = max(1, len(items) // 12)
        samples = [items[i] for i in range(0, len(items), step)][:12]
        print(f"  G{t}: {len(items):4d} ({len(items)*100.0/grand_total:5.1f}%) | {', '.join(samples)}")

    coverage_report(legacy, by_pack)
    print("\nOK: All validations passed!")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
