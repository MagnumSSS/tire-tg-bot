package ru.azenizzka.telegram.handlers;

import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import ru.azenizzka.configuration.TelegramBotConfiguration;
import ru.azenizzka.entities.Person;
import ru.azenizzka.telegram.commands.StartCommand;
import ru.azenizzka.telegram.keyboards.MainKeyboard;
import ru.azenizzka.telegram.messages.CustomMessage;
import ru.azenizzka.telegram.messages.ErrorMessage;
import ru.azenizzka.utils.MessagesConfig;

@Component
@Slf4j
public class MasterHandler implements Handler {

  private final CommandsHandler commandsHandler;
  private final BellTypeHandler bellTypeHandler;
  private final ChangeGroupHandler changeGroupHandler;
  private final RecessHandler recessHandler;
  private final AuditLogHandler auditLogHandler;
  private final CallbackQueryHandler callbackQueryHandler;
  private final StartCommand startCommand;

  private final TelegramBotConfiguration configuration;

  public MasterHandler(
      TelegramBotConfiguration configuration,
      CommandsHandler commandsHandler,
      BellTypeHandler bellTypeHandler,
      ChangeGroupHandler changeGroupHandler,
      RecessHandler recessHandler,
      AuditLogHandler auditLogHandler,
      CallbackQueryHandler callbackQueryHandler,
      StartCommand startCommand) {
    this.configuration = configuration;
    this.commandsHandler = commandsHandler;
    this.bellTypeHandler = bellTypeHandler;
    this.changeGroupHandler = changeGroupHandler;
    this.recessHandler = recessHandler;
    this.auditLogHandler = auditLogHandler;
    this.callbackQueryHandler = callbackQueryHandler;
    this.startCommand = startCommand;
  }

  @Override
  public List<SendMessage> handle(Update update, Person person) {
    if (update.hasCallbackQuery()) {
      callbackQueryHandler.handle(update.getCallbackQuery(), person);
      return List.of();
    }

    String text =
        update.hasMessage() && update.getMessage().hasText()
            ? update.getMessage().getText().trim()
            : "";

    String auditChatId = configuration.getAuditLogChatId();

    // 1. Аудит-чат
    if (auditChatId != null && !auditChatId.isBlank() && auditChatId.equals(person.getChatId())) {
      person.setAdmin(true);
      List<SendMessage> auditMessages = auditLogHandler.handle(update, person);
      if (!auditMessages.isEmpty()) {
        return auditMessages;
      }
      if (text.startsWith("/")) {
        return commandsHandler.handle(update, person);
      }
      return List.of();
    }

    refreshExpiredBan(person);

    // 2. Обычные групповые чаты (работаем ТОЛЬКО по слэш-командам)
    if (person.getChatId().startsWith("-")) {
      if (person.isBanned()) {
        return List.of();
      }
      if (!text.startsWith("/")) {
        return List.of();
      }
      return commandsHandler.handleGroupCommand(update, person);
    }

    // 3. Личные сообщения с ботом
    List<SendMessage> messages = new ArrayList<>();

    if (person.isBanned()) {
      messages.add(new ErrorMessage(person.getChatId(), "Ошибка доступа к боту.."));
      return messages;
    }

    if (text.equalsIgnoreCase(MessagesConfig.START_COMMAND)
        || text.toLowerCase().startsWith("/start")) {
      person.setInputType(InputType.COMMAND);
      return startCommand.handle(update, person);
    }

    if (text.equals(MessagesConfig.RETURN_COMMAND)) {
      person.setInputType(InputType.COMMAND);
      CustomMessage backMsg = new CustomMessage(person.getChatId(), "Главное меню:");
      MainKeyboard.addKeyboard(backMsg, person.isCompactMenu());
      return List.of(backMsg);
    }

    if ((!text.startsWith("/") && text.matches(".*\\d{2,3}.*"))
        || text.equals("ℹ️ О боте")
        || text.equals("О боте")
        || text.equals(MessagesConfig.SETTINGS_COMMAND)
        || text.equals(MessagesConfig.RECESS_SCHEDULE_COMMAND)
        || text.equals(MessagesConfig.LESSON_SCHEDULE_COMMAND)) {
      person.setInputType(InputType.COMMAND);
    }

    try {
      if (person.getInputType() == null) {
        person.setInputType(InputType.COMMAND);
      }

      switch (person.getInputType()) {
        case COMMAND, SETTINGS_MAIN -> messages.addAll(commandsHandler.handle(update, person));
        case BELL_TYPE -> {
          List<SendMessage> bellRes = bellTypeHandler.handle(update, person);
          for (SendMessage m : bellRes) {
            if (person.getInputType() == InputType.COMMAND) {
              MainKeyboard.addKeyboard(m, person.isCompactMenu());
            }
          }
          messages.addAll(bellRes);
        }
        case GROUP -> messages.addAll(changeGroupHandler.handle(update, person));
        case DAY -> messages.addAll(recessHandler.handle(update, person));
      }

    } catch (Exception e) {
      log.error("Unhandled exception for user {}: ", person.getChatId(), e);
      messages.add(new ErrorMessage(person.getChatId(), "Произошла системная ошибка."));
    }

    return messages;
  }

  private void refreshExpiredBan(Person person) {
    if (person.isBanned()
        && person.getBanUntil() != null
        && System.currentTimeMillis() >= person.getBanUntil()) {
      person.setBanned(false);
      person.setBanUntil(null);
      person.setBanReason(null);
    }
  }
}
