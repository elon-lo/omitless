import json
from pathlib import Path
from typing import get_args

import pytest
from pydantic import ValidationError

from omitless_agent.models import ComplianceNotice, ItemAudience, ItemCategory, RecommendationItem

VOCABULARY = json.loads(
    (Path(__file__).parents[2] / "contracts" / "vocabulary.json").read_text(encoding="utf-8")
)


def item(**overrides):
    values = {"section": "IN_LUGGAGE", "name": "雨伞", "quantity": 1, "audience": ["ALL"]}
    values.update(overrides)
    return RecommendationItem(**values)


def test_vocabulary_matches_the_shared_contract():
    assert list(get_args(ItemCategory)) == VOCABULARY["itemCategories"]
    assert list(get_args(ItemAudience)) == VOCABULARY["itemAudiences"]


@pytest.mark.parametrize("category", get_args(ItemCategory))
def test_accepts_every_category(category):
    assert item(category=category).model_dump()["category"] == category


@pytest.mark.parametrize(
    "category", [None, "", "umbrella", "DOCUMENT", "GENERAL_ITEM", "UNDERWEAR"],
)
def test_rejects_unknown_categories(category):
    with pytest.raises(ValidationError):
        item(category=category)


def test_missing_category_falls_back_to_other():
    assert item().category == "OTHER"


@pytest.mark.parametrize("audience", [[], "ALL", ["全员"], ["EVERYONE"]])
def test_rejects_audience_outside_the_enum_array(audience):
    with pytest.raises(ValidationError):
        item(audience=audience)


@pytest.mark.parametrize("title", ["", "很" * 31])
def test_notice_title_is_required_and_short(title):
    with pytest.raises(ValidationError):
        ComplianceNotice(title=title, text="充电宝只能随身携带")
    with pytest.raises(ValidationError):
        ComplianceNotice(text="充电宝只能随身携带")
