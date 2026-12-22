from datetime import date, timedelta
from typing import get_args

from omitless_agent.models import (
    Accommodation,
    ActivityTag,
    AgentRequest,
    SpecialNeed,
    Transportation,
)
from omitless_agent.retrieval.topics import (
    ACCOMMODATION_TOPICS,
    ACTIVITY_TOPICS,
    RESIDENT_TOPICS,
    SPECIAL_NEED_TOPICS,
    TOPICS,
    request_topics,
)


def make_request(**overrides) -> AgentRequest:
    payload = {
        "requestId": "00000000-0000-0000-0000-000000000001",
        "departureCity": {"code": "110000", "name": "北京", "locationId": "101010100"},
        "destinationCity": {"code": "460200", "name": "三亚", "locationId": "101310201"},
        "destinationLatitude": 18.2533,
        "destinationLongitude": 109.5083,
        "tripPurpose": "TOURISM",
        "adultCount": 1,
        "childCount": 0,
        "infantCount": 0,
        "elderlyCount": 0,
        "startDate": (date.today() + timedelta(days=1)).isoformat(),
        "travelDays": 1,
        "transportation": "AIR",
        "airline": "CA",
    }
    payload.update(overrides)
    return AgentRequest.model_validate(payload)


def test_every_enum_value_has_an_explicit_mapping_into_the_vocabulary():
    assert set(RESIDENT_TOPICS) == set(get_args(Transportation))
    assert set(SPECIAL_NEED_TOPICS) == set(get_args(SpecialNeed))
    assert set(ACTIVITY_TOPICS) == set(get_args(ActivityTag))
    assert set(ACCOMMODATION_TOPICS) == set(get_args(Accommodation))
    mapped = [
        topic
        for mapping in (RESIDENT_TOPICS, SPECIAL_NEED_TOPICS, ACTIVITY_TOPICS, ACCOMMODATION_TOPICS)
        for topics in mapping.values()
        for topic in topics
    ]
    assert set(mapped) <= set(TOPICS)


def test_air_selects_resident_topics_including_baggage():
    assert request_topics(make_request()) == [
        "BATTERY", "LIQUID", "ALCOHOL", "FIRE", "SHARP", "BAGGAGE",
    ]


def test_train_never_selects_baggage():
    topics = request_topics(make_request(transportation="TRAIN", airline=None))
    assert topics == ["BATTERY", "LIQUID", "ALCOHOL", "FIRE", "SHARP"]


def test_car_selects_nothing():
    assert request_topics(make_request(
        transportation="CAR", airline=None, childCount=1, specialNeeds=["PREGNANCY"],
    )) == []


def test_child_and_infant_topics_follow_the_travelers():
    assert "CHILD" not in request_topics(make_request())
    with_child = request_topics(make_request(childCount=1))
    assert "CHILD" in with_child and "INFANT_FOOD" not in with_child
    with_infant = request_topics(make_request(infantCount=1))
    assert "CHILD" in with_infant and "INFANT_FOOD" in with_infant


def test_needs_activities_and_camping_add_topics_once_in_vocabulary_order():
    topics = request_topics(make_request(
        specialNeeds=["CHRONIC_MEDICATION", "PREGNANCY", "LIMITED_MOBILITY", "MENSTRUAL_CARE"],
        activityTags=["SNOW", "HIKING", "BEACH"],
        accommodation="CAMPSITE",
    ))
    assert topics[6:] == ["MEDICAL", "PREGNANCY", "MOBILITY", "CAMPING", "SPORTS"]
    assert len(topics) == len(set(topics))
