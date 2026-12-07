package ru.azenizzka.telegram.handlers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;
import ru.azenizzka.configuration.TelegramBotConfiguration;
import ru.azenizzka.entities.Person;
import ru.azenizzka.repositories.PersonRepository;
import ru.azenizzka.services.BellScheduleService;
import ru.azenizzka.services.LessonScheduleService;
import ru.azenizzka.services.PersonService;
import ru.azenizzka.services.StatisticsService;
import ru.azenizzka.telegram.TelegramBot;
import ru.azenizzka.telegram.commands.AboutCommand;
import ru.azenizzka.telegram.commands.ReportCommand;
import ru.azenizzka.telegram.commands.SettingsCommand;
import ru.azenizzka.telegram.commands.StartCommand;
import ru.azenizzka.telegram.commands.TestTriggerCommand;
import ru.azenizzka.telegram.messages.ErrorMessage;

class SecurityAccessControlTest {

  private static final String AUDIT_CHAT_ID = "-100999888";

  private TelegramBotConfiguration configuration;
  private PersonRepository personRepository;
  private AuditLogHandler auditLogHandler;
  private CommandsHandler commandsHandler;
  private MasterHandler masterHandler;
  private ReportCommand reportCommand;
  private TestTriggerCommand testTriggerCommand;
  private StatisticsService statisticsService;

  @BeforeEach
  void setUp() {
    configuration = new TelegramBotConfiguration();
    configuration.setName("tire_test_bot");
    configuration.setToken("123456:TEST_TOKEN");
    configuration.setAuditLogChatId(AUDIT_CHAT_ID);
    configuration.setTestMode(true);

    personRepository = mock(PersonRepository.class);
    PersonService personService = new PersonService(personRepository);
    LessonScheduleService lessonScheduleService = mock(LessonScheduleService.class);
    BellScheduleService bellScheduleService = new BellScheduleService();
    statisticsService = mock(StatisticsService.class);

    auditLogHandler = new AuditLogHandler(configuration, personRepository);
    reportCommand = new ReportCommand(statisticsService);
    testTriggerCommand =
        new TestTriggerCommand(lessonScheduleService, configuration, statisticsService);
    SettingsCommand settingsCommand = new SettingsCommand();
    AboutCommand aboutCommand = new AboutCommand();
    StartCommand startCommand = new StartCommand();
    RecessHandler recessHandler = new RecessHandler(lessonScheduleService, bellScheduleService);

    commandsHandler =
        new CommandsHandler(
            List.of(reportCommand, testTriggerCommand, settingsCommand, aboutCommand, startCommand),
            personService,
            lessonScheduleService,
            bellScheduleService,
            recessHandler,
            settingsCommand,
            aboutCommand);

    masterHandler =
        new MasterHandler(
            configuration,
            commandsHandler,
            new BellTypeHandler(),
            new ChangeGroupHandler(lessonScheduleService),
            recessHandler,
            auditLogHandler,
            new CallbackQueryHandler(configuration, personRepository),
            startCommand);
  }

  private Update createTextUpdate(String chatId, Long userId, String text) {
    Chat chat = new Chat();
    chat.setId(Long.parseLong(chatId));
    chat.setType(chatId.startsWith("-") ? "supergroup" : "private");

    Message message = new Message();
    message.setChat(chat);
    message.setText(text);
    if (userId != null) {
      User user = new User();
      user.setId(userId);
      message.setFrom(user);
    }

    Update update = new Update();
    update.setMessage(message);
    return update;
  }

  @Test
  void nonAdminCannotBanViaErrorPathInMasterHandler() {
    Person attacker = new Person();
    attacker.setChatId("111222");
    attacker.setAdmin(false);
    attacker.setInputType(InputType.COMMAND);

    Person victim = new Person();
    victim.setChatId("333444");
    when(personRepository.findByChatId("333444")).thenReturn(victim);

    Update update = createTextUpdate("111222", 111222L, "/ban 333444 perm hacked");
    List<SendMessage> responses = masterHandler.handle(update, attacker);

    assertEquals(1, responses.size());
    assertTrue(responses.get(0) instanceof ErrorMessage);
    assertFalse(victim.isBanned());
    verify(personRepository, never()).save(victim);
  }

  @Test
  void auditLogHandlerRejectsNonAuditChatEvenIfAdmin() {
    Person user = new Person();
    user.setChatId("111222");
    user.setAdmin(true);

    Person victim = new Person();
    victim.setChatId("333444");
    when(personRepository.findByChatId("333444")).thenReturn(victim);

    Update update = createTextUpdate("111222", 111222L, "/ban 333444 perm nope");
    List<SendMessage> responses = auditLogHandler.handle(update, user);

    assertTrue(responses.isEmpty());
    assertFalse(victim.isBanned());
    verify(personRepository, never()).save(victim);
  }

  @Test
  void auditLogChatAdminCanBanAndUnban() {
    Person auditAdmin = new Person();
    auditAdmin.setChatId(AUDIT_CHAT_ID);
    auditAdmin.setAdmin(true);

    Person target = new Person();
    target.setChatId("333444");
    when(personRepository.findByChatId("333444")).thenReturn(target);

    Update banUpdate = createTextUpdate(AUDIT_CHAT_ID, 555L, "/ban 333444 7d spam");
    List<SendMessage> banResponses = auditLogHandler.handle(banUpdate, auditAdmin);

    assertEquals(1, banResponses.size());
    assertTrue(target.isBanned());
    verify(personRepository).save(target);

    Update unbanUpdate = createTextUpdate(AUDIT_CHAT_ID, 555L, "/unban 333444");
    List<SendMessage> unbanResponses = auditLogHandler.handle(unbanUpdate, auditAdmin);

    assertEquals(1, unbanResponses.size());
    assertFalse(target.isBanned());
  }

  @Test
  void reportAndTestCommandsRequireAdminRights() {
    assertTrue(reportCommand.isRequiredAdminRights());
    assertTrue(testTriggerCommand.isRequiredAdminRights());

    Person regularUser = new Person();
    regularUser.setChatId("111222");
    regularUser.setAdmin(false);
    regularUser.setInputType(InputType.COMMAND);

    List<SendMessage> reportRes =
        masterHandler.handle(createTextUpdate("111222", 111222L, "/report"), regularUser);
    assertTrue(reportRes.get(0) instanceof ErrorMessage);
    verify(statisticsService, never()).sendDailyReport();

    List<SendMessage> testRes =
        masterHandler.handle(createTextUpdate("111222", 111222L, "/test report"), regularUser);
    assertTrue(testRes.get(0) instanceof ErrorMessage);
    verify(statisticsService, never()).sendDailyReport();
  }

  @Test
  void groupSettingsRequiresGroupAdminAndSupportsAnonymousAdmin() {
    String groupChatId = "-100123456";
    Person group = new Person();
    group.setChatId(groupChatId);

    TelegramBot mockBot = mock(TelegramBot.class);
    when(mockBot.getBotUsername()).thenReturn("tire_test_bot");
    when(mockBot.isGroupAdmin(groupChatId, 777L)).thenReturn(false);
    when(mockBot.isGroupAdmin(groupChatId, 888L)).thenReturn(true);

    try (MockedStatic<TelegramBot> mocked = Mockito.mockStatic(TelegramBot.class)) {
      mocked.when(TelegramBot::getInstance).thenReturn(mockBot);

      List<SendMessage> nonAdminRes =
          commandsHandler.handleGroupCommand(
              createTextUpdate(groupChatId, 777L, "/settings"), group);
      assertEquals(1, nonAdminRes.size());
      assertTrue(nonAdminRes.get(0) instanceof ErrorMessage);

      List<SendMessage> otherBotRes =
          commandsHandler.handleGroupCommand(
              createTextUpdate(groupChatId, 888L, "/settings@other_bot"), group);
      assertTrue(otherBotRes.isEmpty());

      List<SendMessage> adminRes =
          commandsHandler.handleGroupCommand(
              createTextUpdate(groupChatId, 888L, "/settings@tire_test_bot"), group);
      assertEquals(1, adminRes.size());
      assertFalse(adminRes.get(0) instanceof ErrorMessage);

      // Анонимный админ (getFrom() == null, senderChat == чат группы)
      Update anonUpdate = createTextUpdate(groupChatId, null, "/settings");
      Chat senderChat = new Chat();
      senderChat.setId(Long.parseLong(groupChatId));
      anonUpdate.getMessage().setSenderChat(senderChat);

      List<SendMessage> anonRes = commandsHandler.handleGroupCommand(anonUpdate, group);
      assertEquals(1, anonRes.size());
      assertFalse(anonRes.get(0) instanceof ErrorMessage);
    }
  }

  @Test
  void expiredBanIsClearedInMasterHandler() {
    Person user = new Person();
    user.setChatId("111222");
    user.setBanned(true);
    user.setBanUntil(System.currentTimeMillis() - 10_000L);
    user.setBanReason("old");
    user.setInputType(InputType.COMMAND);

    List<SendMessage> res =
        masterHandler.handle(createTextUpdate("111222", 111222L, "/start"), user);

    assertFalse(user.isBanned());
    assertFalse(res.get(0) instanceof ErrorMessage);
  }

  @Test
  void bannedPersonIsNotDeletedOn403Error() throws Exception {
    Person banned = new Person();
    banned.setChatId("444555");
    banned.setBanned(true);
    when(personRepository.findByChatId("444555")).thenReturn(banned);

    TelegramBot bot = Mockito.spy(new TelegramBot(personRepository, configuration, masterHandler));
    TelegramApiRequestException forbidden = mock(TelegramApiRequestException.class);
    when(forbidden.getErrorCode()).thenReturn(403);
    when(forbidden.getApiResponse()).thenReturn("Forbidden: bot was blocked by the user");
    when(forbidden.getMessage()).thenReturn("Forbidden: bot was blocked by the user");
    Mockito.doThrow(forbidden).when(bot).execute(any(SendMessage.class));

    bot.sendMessage(List.of(new SendMessage("444555", "test")));

    verify(personRepository, never()).delete(banned);
  }

  @Test
  void groupChatWithoutWriteRightsDisablesNotificationsInsteadOfDeleting() throws Exception {
    String groupChatId = "-100555666";
    Person group = new Person();
    group.setChatId(groupChatId);
    group.setNotificationsEnabled(true);
    when(personRepository.findByChatId(groupChatId)).thenReturn(group);

    TelegramBot bot = Mockito.spy(new TelegramBot(personRepository, configuration, masterHandler));
    TelegramApiRequestException noRights = mock(TelegramApiRequestException.class);
    when(noRights.getErrorCode()).thenReturn(400);
    when(noRights.getApiResponse()).thenReturn("Bad Request: have no rights to send a message");
    when(noRights.getMessage()).thenReturn("Bad Request: have no rights to send a message");
    Mockito.doThrow(noRights).when(bot).execute(any(SendMessage.class));

    doReturn(null).when(personRepository).save(any(Person.class));
    bot.sendMessage(List.of(new SendMessage(groupChatId, "test")));

    verify(personRepository, never()).delete(group);
    assertFalse(group.isNotificationsEnabled());
    verify(personRepository).save(group);
  }
}
