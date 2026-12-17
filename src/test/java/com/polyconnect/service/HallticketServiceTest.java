package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.controller.HallticketController;
import com.polyconnect.exception.SbtetServiceException;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HallticketServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void getExamMonthsSupportsSupplementaryStudentType2() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        HallticketService service = new HallticketService(restTemplate, mapper);

        String suppResponse = """
                {"Table":[{"ResponceCode":"200","ResponceDescription":"Data Sucessfully Pushed."}],"Table1":[{"Id":104,"ExamYearMonth":"DEC-2026","SequenceId":91.0}]}
                """;
        when(restTemplate.getForObject(
                contains("StudentTypeId={studentTypeId}"),
                eq(String.class),
                eq(2)
        )).thenReturn(suppResponse);

        JsonNode result = service.getExamMonths(2);
        assertEquals(104, result.path("Table1").get(0).path("Id").asInt());
        assertEquals("DEC-2026", result.path("Table1").get(0).path("ExamYearMonth").asText());
        verify(restTemplate).getForObject(
                "https://www.sbtet.telangana.gov.in/api/api/PreExamination/GetExamMonthYearForHallticketandFeepayment?DataTypeId=2&StudentTypeId={studentTypeId}",
                String.class,
                2
        );
    }

    @Test
    void getHallticketRoutesBacklogToGetBacklogHallticketWithExammonthyearid() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        HallticketService service = new HallticketService(restTemplate, mapper);

        String doubleEncodedBacklog = mapper.valueToTree(
                "{\"Table\":[{\"ResponseCode\":\"400\",\"ResponseDescription\":\"Pl Pay Fee To Download Hall Ticket.\"}]}"
        ).toString();
        when(restTemplate.getForObject(
                contains("GetBacklogHallticket"),
                eq(String.class),
                eq("123"),
                eq(104),
                eq("23001-CS-001"),
                eq(2)
        )).thenReturn(doubleEncodedBacklog);

        JsonNode backlogResult = service.getHallticket("23001-CS-001", "123", 104, 2);
        assertEquals("400", backlogResult.path("Table").get(0).path("ResponseCode").asText());
        assertEquals("Pl Pay Fee To Download Hall Ticket.", backlogResult.path("Table").get(0).path("ResponseDescription").asText());

        verify(restTemplate).getForObject(
                "https://www.sbtet.telangana.gov.in/api/api/PreExamination/GetBacklogHallticket?DateOfBirth={dob}&Exammonthyearid={emyr}&Pin={pin}&StudentTypeId={studentTypeId}",
                String.class,
                "123",
                104,
                "23001-CS-001",
                2
        );
    }

    @Test
    void getHallticketRoutesRegularToGetRegularHallticketWithEmyr() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        HallticketService service = new HallticketService(restTemplate, mapper);

        String regularJson = "{\"Table\":[{\"ResponseCode\":\"200\"}],\"Table1\":[{\"Pin\":\"23001-CS-001\"}]}";
        when(restTemplate.getForObject(
                contains("GetRegularHallticket"),
                eq(String.class),
                eq("123"),
                eq(103),
                eq("23001-CS-001"),
                eq(1)
        )).thenReturn(regularJson);

        JsonNode result = service.getHallticket("23001-CS-001", "123", 103, 1);
        assertEquals("23001-CS-001", result.path("Table1").get(0).path("Pin").asText());
        verify(restTemplate).getForObject(
                "https://www.sbtet.telangana.gov.in/api/api/PreExamination/GetRegularHallticket?DateOfBirth={dob}&EMYR={emyr}&Pin={pin}&StudentTypeId={studentTypeId}",
                String.class,
                "123",
                103,
                "23001-CS-001",
                1
        );
    }

    @Test
    void controllerResolvesSupplementaryAndBacklogExamType() {
        HallticketService service = mock(HallticketService.class);
        HallticketController controller = new HallticketController(service);

        controller.getExamMonths(null, "Supplementary");
        controller.getExamMonths(null, "Backlog");
        controller.viewHallticket("23001-CS-001", "123", 104, 2, "Supplementary");
        controller.viewHallticket("23001-CS-001", "123", 103, null, null);

        verify(service, times(2)).getExamMonths(2);
        verify(service).getHallticket("23001-CS-001", "123", 104, 2);
        verify(service).getHallticket("23001-CS-001", "123", 103, 1);
    }

    @Test
    void upstreamFailureMapsToSbtetServiceException() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        HallticketService service = new HallticketService(restTemplate, mapper);

        when(restTemplate.getForObject(anyString(), eq(String.class), anyInt()))
                .thenThrow(new ResourceAccessException("Read timed out"));

        SbtetServiceException ex = assertThrows(SbtetServiceException.class, () -> service.getExamMonths(2));
        assertTrue(ex.getMessage().contains("SBTET hall ticket exam sessions service is temporarily unavailable."));
    }
}
