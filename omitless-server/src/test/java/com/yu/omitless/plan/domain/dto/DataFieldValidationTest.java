package com.yu.omitless.plan.domain.dto;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.common.domain.dto.PageQueryDTO;
import com.yu.omitless.plan.enums.Airline;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证数据字段的必填约束、零值语义与分页默认值
 *
 * @author elonlo
 * @since 0.1.0
 */
class DataFieldValidationTest {

    @Test
    void acceptsEmptyAnd600CharacterNotesButRejectsLongerNotes() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (Class<?> type : List.of(AddPackingItemDTO.class, PatchPackingItemDTO.class)) {
                assertTrue(validator.validateValue(type, "recommendationNote", "").isEmpty());
                assertTrue(validator.validateValue(type, "recommendationNote", "衣".repeat(600)).isEmpty());
                assertFalse(validator.validateValue(type, "recommendationNote", "衣".repeat(601)).isEmpty());
            }
        }
    }

    @Test
    void rejectsMissingAndNullGenerationNumbersButAcceptsZeroTravelers() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String field : List.of("adultCount", "childCount", "infantCount", "elderlyCount", "travelDays", "tripPurpose")) {
                GeneratePlanDTO missing = mapper.readValue("{}", GeneratePlanDTO.class);
                GeneratePlanDTO explicitNull = mapper.readValue("{\"" + field + "\":null}", GeneratePlanDTO.class);
                assertFalse(validator.validateProperty(missing, field).isEmpty(), field);
                assertFalse(validator.validateProperty(explicitNull, field).isEmpty(), field);
            }
            for (String field : List.of("adultCount", "childCount", "infantCount", "elderlyCount")) {
                assertTrue(validator.validateValue(GeneratePlanDTO.class, field, 0).isEmpty(), field);
                assertFalse(validator.validateValue(GeneratePlanDTO.class, field, -1).isEmpty(), field);
            }
            assertFalse(validator.validateValue(GeneratePlanDTO.class, "travelDays", 0).isEmpty());
            assertTrue(validator.validateValue(GeneratePlanDTO.class, "travelDays", 1).isEmpty());
        }
    }

    @Test
    void rejectsUnknownEnumValuesWhileParsing() {
        ObjectMapper mapper = new ObjectMapper();
        for (String json : List.of("{\"tripPurpose\":\"LEISURE\"}", "{\"transportation\":\"BOAT\"}",
                "{\"airline\":\"OTHER\"}", "{\"baggageMode\":\"NONE\"}", "{\"accommodation\":\"HOSTEL\"}",
                "{\"activityTags\":[\"LEISURE\"]}", "{\"specialNeeds\":[\"INFANT\"]}")) {
            assertThrows(JsonMappingException.class, () -> mapper.readValue(json, GeneratePlanDTO.class), json);
        }
        for (String json : List.of("{\"section\":\"KITCHEN\"}", "{\"category\":\"umbrella\"}", "{\"audience\":[\"EVERYONE\"]}", "{\"state\":\"DONE\"}")) {
            assertThrows(JsonMappingException.class, () -> mapper.readValue(json, PatchPackingItemDTO.class), json);
        }
    }

    @Test
    void airlineUsesItsIataCodeOnTheWire() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GeneratePlanDTO dto = mapper.readValue("{\"airline\":\"9C\"}", GeneratePlanDTO.class);
        assertEquals(Airline.SPRING_AIRLINES, dto.getAirline());
        assertEquals("9C", mapper.readTree(mapper.writeValueAsString(dto)).path("airline").asText());
    }

    @Test
    void requiresCityLocationId() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String value : new String[] {null, "", " "}) {
                assertFalse(validator.validateValue(CityInfoDTO.class, "locationId", value).isEmpty(), String.valueOf(value));
            }
            assertTrue(validator.validateValue(CityInfoDTO.class, "locationId", "101010100").isEmpty());
        }
    }

    @Test
    void rejectsMissingNullAndOutOfRangeItemQuantity() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String json : List.of("{}", "{\"quantity\":null}", "{\"quantity\":0}", "{\"quantity\":100}")) {
                AddPackingItemDTO dto = mapper.readValue(json, AddPackingItemDTO.class);
                assertFalse(validator.validateProperty(dto, "quantity").isEmpty(), json);
            }
            assertTrue(validator.validateValue(AddPackingItemDTO.class, "quantity", 1).isEmpty());
            assertTrue(validator.validateValue(AddPackingItemDTO.class, "quantity", 99).isEmpty());
        }
    }

    @Test
    void batchValidatesNestedChangesListSizeAndExplicitNull() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validate(mapper.readValue("{}", ApplyChangesDTO.class)).isEmpty());
            for (String json : List.of("{\"adds\":null}", "{\"edits\":null}", "{\"adds\":[null]}",
                    "{\"adds\":[{\"name\":\"雨伞\",\"section\":\"IN_LUGGAGE\",\"quantity\":0,\"audience\":[\"ALL\"]}]}",
                    "{\"edits\":[{\"edit\":{\"quantity\":2}}]}", "{\"edits\":[{\"itemId\":\"7\"}]}",
                    "{\"edits\":[{\"itemId\":\"7\",\"edit\":{\"quantity\":100}}]}")) {
                assertFalse(validator.validate(mapper.readValue(json, ApplyChangesDTO.class)).isEmpty(), json);
            }
            ApplyChangesDTO valid = mapper.readValue("{\"edits\":[{\"itemId\":\"7\",\"edit\":{\"state\":\"SKIPPED\"}}]}",
                    ApplyChangesDTO.class);
            assertTrue(validator.validate(valid).isEmpty());
            assertEquals(7L, valid.getEdits().get(0).getItemId());
            PackingItemEditDTO edit = valid.getEdits().get(0);
            ApplyChangesDTO oversized = new ApplyChangesDTO();
            oversized.setEdits(Collections.nCopies(21, edit));
            assertFalse(validator.validate(oversized).isEmpty());
        }
    }

    @Test
    void preservesPaginationDefaultsAndRejectsExplicitNull() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            PageQueryDTO defaults = mapper.readValue("{}", PageQueryDTO.class);
            assertEquals(1L, defaults.getPageNo());
            assertEquals(6L, defaults.getPageSize());
            assertTrue(validator.validate(defaults).isEmpty());

            PageQueryDTO empty = mapper.readValue("{\"pageNo\":null,\"pageSize\":null}", PageQueryDTO.class);
            assertNull(empty.getPageNo());
            assertNull(empty.getPageSize());
            assertEquals(2, validator.validate(empty).size());
        }
    }
}
