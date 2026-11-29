"""Game rules, directory paths, and shared constants for Australian lotteries."""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class GameSpec:
    """Configuration defining rules and regime boundaries for a lottery game."""

    key: str
    slug: str
    name: str
    main_count: int
    main_max: int
    pb_max: int | None
    supp_count: int
    current_regime: str
    current_regime_min_draw: int
    pb_barrel_min_draw: int | None
    next_weekday: int  # 0=Mon .. 6=Sun
    div1_odds: int
    default_mc_candidates: int = 500_000
    draw_weekdays: tuple[int, ...] = ()  # 0=Mon .. 6=Sun
    draw_number_step: int = 1
    winner_cap: int | None = None
    crowd_density_lambda: float = 0.45


POWERBALL_SPEC = GameSpec(
    key="powerball",
    slug="powerball",
    name="Australian Powerball",
    main_count=7,
    main_max=35,
    pb_max=20,
    supp_count=0,
    current_regime="7_35_pb20",
    current_regime_min_draw=1144,
    pb_barrel_min_draw=877,
    next_weekday=3,  # Thursday
    div1_odds=134_490_400,
    draw_weekdays=(3,),
    draw_number_step=1,
)

OZ_LOTTO_SPEC = GameSpec(
    key="oz_lotto",
    slug="oz-lotto",
    name="Oz Lotto",
    main_count=7,
    main_max=47,
    pb_max=None,
    supp_count=3,
    current_regime="7_47_supp3",
    current_regime_min_draw=1474,
    pb_barrel_min_draw=None,
    next_weekday=1,  # Tuesday
    div1_odds=62_891_499,
    draw_weekdays=(1,),
    draw_number_step=1,
)

SATURDAY_LOTTO_SPEC = GameSpec(
    key="saturday_lotto",
    slug="tattslotto",
    name="Saturday Lotto",
    main_count=6,
    main_max=45,
    pb_max=None,
    supp_count=2,
    current_regime="6_45_supp2",
    current_regime_min_draw=3801,
    pb_barrel_min_draw=None,
    next_weekday=5,  # Saturday
    div1_odds=8_145_060,
    draw_weekdays=(5,),
    draw_number_step=2,
)

WEEKDAY_WINDFALL_SPEC = GameSpec(
    key="weekday_windfall",
    slug="weekday-windfall",
    name="Weekday Windfall",
    main_count=6,
    main_max=45,
    pb_max=None,
    supp_count=2,
    current_regime="6_45_supp2",
    current_regime_min_draw=4392,
    pb_barrel_min_draw=None,
    next_weekday=0,  # Mon/Wed/Fri
    div1_odds=8_145_060,
    draw_weekdays=(0, 2, 4),
    draw_number_step=1,
    winner_cap=6,
    crowd_density_lambda=4.2,
)

SET_FOR_LIFE_SPEC = GameSpec(
    key="set_for_life",
    slug="set-for-life",
    name="Set for Life",
    main_count=7,
    main_max=44,
    pb_max=None,
    supp_count=2,
    current_regime="7_44_supp2",
    current_regime_min_draw=3500,
    pb_barrel_min_draw=None,
    next_weekday=0,  # Daily Mon..Sun
    div1_odds=38_320_568,
    draw_weekdays=(0, 1, 2, 3, 4, 5, 6),
    draw_number_step=1,
    winner_cap=4,
    crowd_density_lambda=2.6,
)

GAMES: dict[str, GameSpec] = {
    "powerball": POWERBALL_SPEC,
    "oz_lotto": OZ_LOTTO_SPEC,
}

ALL_GAMES: dict[str, GameSpec] = {
    "powerball": POWERBALL_SPEC,
    "oz_lotto": OZ_LOTTO_SPEC,
    "saturday_lotto": SATURDAY_LOTTO_SPEC,
    "weekday_windfall": WEEKDAY_WINDFALL_SPEC,
    "set_for_life": SET_FOR_LIFE_SPEC,
}

BASE_DIR = Path(__file__).resolve().parent.parent
DATA_DIR = BASE_DIR / "data"
CACHE_DIR = DATA_DIR / "cache"
RAW_DIR = DATA_DIR / "raw"
PROCESSED_DIR = DATA_DIR / "processed"
OUTPUT_DIR = BASE_DIR / "outputs"
FIGURES_DIR = OUTPUT_DIR / "figures"

RANDOM_SEED = 42
WARMUP_DRAWS = 25
