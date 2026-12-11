package ru.azenizzka.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import ru.azenizzka.entities.Person;
import ru.azenizzka.telegram.commands.AboutCommand;
import ru.azenizzka.telegram.commands.SettingsCommand;
import ru.azenizzka.telegram.handlers.CommandsHandler;
import ru.azenizzka.telegram.handlers.RecessHandler;
import ru.azenizzka.utils.BellType;
import ru.azenizzka.utils.Day;

class BellScheduleServiceTest {

  private final BellScheduleService bellService = new BellScheduleService();

  @Test
  void testGetBellTimeForMonday() {
    String zeroPair = bellService.getBellTime(Day.MONDAY, 0);
    assertEquals("08:30–09:15", zeroPair, "Нулевая пара понедельника должна быть с 08:30 до 09:15");
    assertEquals("", bellService.getBellTime(Day.TUESDAY, 0), "Во вторник 0-й пары нет");

    String time = bellService.getBellTime(Day.MONDAY, 1);
    assertFalse(time.isBlank(), "Расписание на 1 пару понедельника не должно быть пустым");
    assertTrue(time.contains("09:20"), "Первая пара понедельника должна начинаться в 09:20");
  }

  @Test
  void testScheduleFormattingOutput() {
    String output = BellScheduleService.getStringWithSchedule(BellType.MAIN);
    assertTrue(output.contains("1 пара:"), "В выводе должна присутствовать нумерация пар");
    assertTrue(output.contains("08:30"), "Основное расписание должно начинаться в 08:30");

    String mondayOutput = BellScheduleService.getStringWithSchedule(BellType.MONDAY);
    assertTrue(
        mondayOutput.contains("0 пара (Разговоры о важном):"),
        "В расписании звонков на понедельник должна отображаться 0 пара");
    assertTrue(mondayOutput.contains("08:30 09:15"), "Время 0 пары должно быть 08:30 09:15");
  }

  @Test
  void testGroupBellsCommandIncludesZeroPairOnMonday() {
    CommandsHandler commandsHandler =
        new CommandsHandler(
            List.of(),
            mock(PersonService.class),
            mock(LessonScheduleService.class),
            bellService,
            mock(RecessHandler.class),
            new SettingsCommand(),
            new AboutCommand());

    Person group = new Person();
    group.setChatId("-10012345");

    Chat chat = new Chat();
    chat.setId(-10012345L);
    Message msg = new Message();
    msg.setChat(chat);
    msg.setText("/bells");
    Update update = new Update();
    update.setMessage(msg);

    List<SendMessage> res = commandsHandler.handleGroupCommand(update, group);
    assertEquals(1, res.size());
    String text = res.get(0).getText();
    assertTrue(text.contains("*0 пара (Разговоры о важном):* `08:30–09:15`"));
    assertTrue(text.contains("*1 пара:* `09:20–10:05 | 10:10–10:55`"));
  }
}
