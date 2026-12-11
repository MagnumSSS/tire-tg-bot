package ru.azenizzka.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.azenizzka.configuration.TelegramBotConfiguration;
import ru.azenizzka.entities.Person;
import ru.azenizzka.telegram.handlers.RecessHandler;
import ru.azenizzka.utils.Day;

class LessonScheduleServiceTest {

  private LessonScheduleService scheduleService;
  private RecessHandler recessHandler;

  @BeforeEach
  void setUp() {
    PersonService personService = mock(PersonService.class);
    BellScheduleService bellScheduleService = new BellScheduleService();
    TelegramBotConfiguration configuration = new TelegramBotConfiguration();
    scheduleService = new LessonScheduleService(personService, bellScheduleService, configuration);
    recessHandler = new RecessHandler(scheduleService, bellScheduleService);
  }

  @Test
  void mondayZeroPairTalksAboutImportantDoesNotBecomeFirstPairOrShiftWeek() {
    String html =
        """
        <table>
          <tr><td></td><td></td><td colspan='3'>К-241</td><td colspan='3'>РП-261</td></tr>
          <tr><td></td><td></td><td>н/п</td><td>Дисциплина</td><td>каб</td><td>н/п</td><td>Дисциплина</td><td>каб</td></tr>
          <tr><td></td><td></td><td>&nbsp;</td><td>Разговоры о важном</td><td>406</td><td>&nbsp;</td><td>Разговоры о важном</td><td>102</td></tr>
          <tr><td></td><td rowspan='6'>&nbsp;</td><td>1</td><td>Инженерная графика</td><td>306</td><td>1</td><td>Инженерная графика</td><td>203</td></tr>
          <tr><td></td><td>2</td><td>История</td><td>307</td><td>2</td><td>Литература</td><td>407</td></tr>
          <tr><td></td><td>3</td><td>Информатика</td><td>405</td><td>3</td><td>Математика</td><td>302</td></tr>
          <tr><td></td><td>4</td><td></td><td></td><td>4</td><td></td><td></td></tr>
          <tr><td></td><td>5</td><td></td><td></td><td>5</td><td></td><td></td></tr>
          <tr><td></td><td>6</td><td></td><td></td><td>6</td><td>Физика</td><td>111</td></tr>
          <tr><td></td><td rowspan='6'>ВТ</td><td>1</td><td>История</td><td>307</td><td>1</td><td>ПФиИ</td><td>203</td></tr>
          <tr><td></td><td>2</td><td></td><td></td><td>2</td><td>Математика</td><td>302</td></tr>
          <tr><td></td><td>3</td><td></td><td></td><td>3</td><td>Информатика</td><td>405</td></tr>
          <tr><td></td><td>4</td><td></td><td></td><td>4</td><td></td><td></td></tr>
          <tr><td></td><td>5</td><td></td><td></td><td>5</td><td></td><td></td></tr>
          <tr><td></td><td>6</td><td></td><td></td><td>6</td><td></td><td></td></tr>
        </table>
        """;

    scheduleService.parseRawSheet(html);

    List<List<String>> monday = scheduleService.getLessons(261, Day.MONDAY);
    assertEquals(
        List.of(
            List.of("0", "Разговоры о важном", "102"),
            List.of("1", "Инженерная графика", "203"),
            List.of("2", "Литература", "407"),
            List.of("3", "Математика", "302"),
            List.of("6", "Физика", "111")),
        monday);

    List<List<String>> tuesday = scheduleService.getLessons(261, Day.TUESDAY);
    assertEquals(
        List.of(
            List.of("1", "ПФиИ", "203"),
            List.of("2", "Математика", "302"),
            List.of("3", "Информатика", "405")),
        tuesday);

    Person person = new Person();
    person.setGroupNum(261);
    String formatted = recessHandler.formatDaySchedule(person, Day.MONDAY, "понедельник");
    assertTrue(formatted.contains("*0 пара:* Разговоры о важном\n*Кабинет:* 102\n⏱ `08:30–09:15`"));
    assertTrue(
        formatted.contains(
            "*1 пара:* Инженерная графика\n*Кабинет:* 203\n⏱ `09:20–10:05 | 10:10–10:55`"));

    String detailed =
        scheduleService.buildDetailedScheduleText(261, Day.MONDAY, "Понедельник", false);
    assertTrue(detailed.contains("*0 пара:* Разговоры о важном"));
    assertTrue(detailed.contains("08:30–09:15"));
  }

  @Test
  void emptyZeroRowAndTrailingDayLabelsKeepSixthPairsInCorrectDays() {
    String html =
        """
        <table>
          <tr><td></td><td></td><td colspan='3'>Э-321</td><td colspan='3'>М-351</td></tr>
          <tr><td></td><td></td><td>н/п</td><td>Дисциплина</td><td>каб</td><td>н/п</td><td>Дисциплина</td><td>каб</td></tr>
          <tr><td></td><td></td><td></td><td></td><td></td><td></td><td></td><td></td></tr>
          <tr><td></td><td rowspan='5'></td><td>1</td><td>Учебная практика</td><td></td><td>1</td><td>Учебная практика</td><td></td></tr>
          <tr><td></td><td>2</td><td>Учебная практика</td><td></td><td>2</td><td>Учебная практика</td><td></td></tr>
          <tr><td></td><td>3</td><td>Учебная практика</td><td></td><td>3</td><td>Учебная практика</td><td></td></tr>
          <tr><td></td><td>4</td><td></td><td></td><td>4</td><td></td><td></td></tr>
          <tr><td></td><td>5</td><td></td><td></td><td>5</td><td></td><td></td></tr>
          <tr><td></td><td>ПН</td><td>6</td><td></td><td></td><td>6</td><td></td><td></td></tr>
          <tr><td></td><td rowspan='5'></td><td>1</td><td>БЖ</td><td>403</td><td>1</td><td></td><td></td></tr>
          <tr><td></td><td>2</td><td>Математика</td><td>202</td><td>2</td><td></td><td></td></tr>
          <tr><td></td><td>3</td><td>Метрология</td><td>310</td><td>3</td><td></td><td></td></tr>
          <tr><td></td><td>4</td><td></td><td></td><td>4</td><td></td><td></td></tr>
          <tr><td></td><td>5</td><td></td><td></td><td>5</td><td>Математика (ЭКЗАМЕН)</td><td>302</td></tr>
          <tr><td></td><td>ВТ</td><td>6</td><td></td><td></td><td>6</td><td>Математика (ЭКЗАМЕН)</td><td></td></tr>
          <tr><td></td><td rowspan='6'>СР</td><td>1</td><td></td><td></td><td>1</td><td>Технологическое оборудование (ЭКЗАМЕН)</td><td>401</td></tr>
          <tr><td></td><td>2</td><td></td><td></td><td>2</td><td>Технологическое оборудование (ЭКЗАМЕН)</td><td></td></tr>
          <tr><td></td><td>3</td><td></td><td></td><td>3</td><td>Технологическое оборудование (ЭКЗАМЕН)</td><td></td></tr>
          <tr><td></td><td>4</td><td></td><td></td><td>4</td><td></td><td></td></tr>
          <tr><td></td><td>5</td><td></td><td></td><td>5</td><td></td><td></td></tr>
          <tr><td></td><td>6</td><td></td><td></td><td>6</td><td></td><td></td></tr>
        </table>
        """;

    scheduleService.parseRawSheet(html);

    assertEquals(
        List.of(
            List.of("5", "Математика (ЭКЗАМЕН)", "302"),
            List.of("6", "Математика (ЭКЗАМЕН)", "302")),
        scheduleService.getLessons(351, Day.TUESDAY));

    assertEquals(
        List.of(
            List.of("1", "Технологическое оборудование (ЭКЗАМЕН)", "401"),
            List.of("2", "Технологическое оборудование (ЭКЗАМЕН)", "401"),
            List.of("3", "Технологическое оборудование (ЭКЗАМЕН)", "401")),
        scheduleService.getLessons(351, Day.WEDNESDAY));
  }

  @Test
  void legacySixRowMondayWithoutZeroRowAndExplicitZeroPairWorkCorrectly() {
    String html =
        """
        <table>
          <tr><td></td><td></td><td colspan='3'>С-111</td></tr>
          <tr><td></td><td></td><td>н/п</td><td>Дисциплина</td><td>каб</td></tr>
          <tr><td></td><td rowspan='6'>ПН</td><td>1</td><td>Математика</td><td>202</td></tr>
          <tr><td></td><td>2</td><td>Физика</td><td>205</td></tr>
          <tr><td></td><td>3</td><td></td><td></td></tr>
          <tr><td></td><td>4</td><td></td><td></td></tr>
          <tr><td></td><td>5</td><td></td><td></td></tr>
          <tr><td></td><td>6</td><td></td><td></td></tr>
          <tr><td></td><td rowspan='6'>ВТ</td><td>0</td><td>Разговоры о важном</td><td>101</td></tr>
          <tr><td></td><td>1</td><td>История</td><td>308</td></tr>
          <tr><td></td><td>2</td><td></td><td></td></tr>
          <tr><td></td><td>3</td><td></td><td></td></tr>
          <tr><td></td><td>4</td><td></td><td></td></tr>
          <tr><td></td><td>5</td><td></td><td></td></tr>
        </table>
        """;

    scheduleService.parseRawSheet(html);

    assertEquals(
        List.of(List.of("1", "Математика", "202"), List.of("2", "Физика", "205")),
        scheduleService.getLessons(111, Day.MONDAY));
    assertEquals(
        List.of(List.of("0", "Разговоры о важном", "101"), List.of("1", "История", "308")),
        scheduleService.getLessons(111, Day.TUESDAY));
    assertFalse(scheduleService.getSchedule(111, Day.MONDAY).isBlank());
  }
}
