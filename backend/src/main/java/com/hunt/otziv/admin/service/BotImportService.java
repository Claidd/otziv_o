package com.hunt.otziv.admin.service;

import com.hunt.otziv.admin.repository.BotImportOriginRepository;
import com.hunt.otziv.admin.repository.BotImportOriginRepository.Origin;
import com.hunt.otziv.b_bots.model.Bot;
import com.hunt.otziv.b_bots.model.StatusBot;
import com.hunt.otziv.b_bots.repository.BotsRepository;
import com.hunt.otziv.b_bots.repository.StatusBotRepository;
import com.hunt.otziv.business_audit.service.BusinessAuditService;
import com.hunt.otziv.c_cities.model.City;
import com.hunt.otziv.c_cities.repository.CityRepository;
import com.hunt.otziv.u_users.model.Worker;
import com.hunt.otziv.u_users.repository.WorkerRepository;
import com.hunt.otziv.uploads.service.FileUploadGuard;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class BotImportService {

    private static final String DEFAULT_FIO = "Впиши Имя Фамилию";
    private static final int DEFAULT_COUNTER = 0;
    private static final boolean DEFAULT_ACTIVE = true;
    private static final long DEFAULT_STATUS_ID = 1L;
    private static final long DEFAULT_WORKER_ID = 5L;
    private static final long DEFAULT_CITY_ID = 325L;
    private static final int LOGIN_CHUNK_SIZE = 900;

    private static final Map<String, String> HEADER_ALIASES = Map.ofEntries(
            Map.entry("bot_login", "bot_login"),
            Map.entry("login", "bot_login"),
            Map.entry("bot_password", "bot_password"),
            Map.entry("password", "bot_password"),
            Map.entry("bot_fio", "bot_fio"),
            Map.entry("fio", "bot_fio"),
            Map.entry("bot_counter", "bot_counter"),
            Map.entry("counter", "bot_counter"),
            Map.entry("bot_active", "bot_active"),
            Map.entry("active", "bot_active"),
            Map.entry("bot_status", "bot_status"),
            Map.entry("status", "bot_status"),
            Map.entry("bot_worker", "bot_worker"),
            Map.entry("worker", "bot_worker"),
            Map.entry("bot_city_id", "bot_city_id"),
            Map.entry("city_id", "bot_city_id")
    );

    private final BotsRepository botsRepository;
    private final StatusBotRepository statusBotRepository;
    private final WorkerRepository workerRepository;
    private final CityRepository cityRepository;
    private final BusinessAuditService businessAuditService;
    private final FileUploadGuard fileUploadGuard;
    private final BotImportOriginRepository originRepository;
    private final BotDuplicateReportService duplicateReportService;

    @Transactional
    public BotImportResult importBots(MultipartFile file) {
        return importBots(file, null);
    }

    @Transactional
    public BotImportResult importBots(MultipartFile file, Long cityId) {
        if (file == null || file.isEmpty()) {
            throw badRequest("Файл не выбран");
        }

        String extension = fileUploadGuard.requireSupportedAccountImportFile(file);
        boolean textPairs = "txt".equals(extension);
        List<List<String>> rows = readRows(file, extension);
        int headerRow = 0;
        while (headerRow < rows.size() && !hasContent(rows.get(headerRow))) {
            headerRow++;
        }
        if (headerRow == rows.size()) {
            throw badRequest("Файл не содержит аккаунтов");
        }

        String sourceFile = sourceFileName(file);
        // Acquire before any database reads so concurrent imports see the preceding commit.
        originRepository.lockImports();
        Long cityOverrideId = validCityOverrideId(cityId);
        LocalDateTime importedAt = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        boolean hasHeader = !textPairs && hasHeader(rows.get(headerRow));
        Map<String, Integer> headers = hasHeader ? headerIndexes(rows.get(headerRow)) : Map.of();
        int firstDataRow = hasHeader ? headerRow + 1 : headerRow;

        int totalRows = 0;
        List<String> errors = new ArrayList<>();
        List<ImportedBotRow> importedRows = new ArrayList<>();

        for (int index = firstDataRow; index < rows.size(); index++) {
            List<String> row = rows.get(index);
            if (!hasContent(row)) {
                continue;
            }

            totalRows++;
            try {
                if (textPairs) {
                    row = textPair(row.getFirst(), index + 1);
                }
                ImportedBotRow importedRow = toImportedRow(row, hasHeader, headers, index + 1, cityOverrideId);
                importedRows.add(importedRow);
            } catch (RowImportException exception) {
                errors.add(exception.getMessage());
            }
        }

        Map<String, Origin> origins = findOrigins(importedRows);
        List<DuplicateRow> duplicateRows = new ArrayList<>();
        Map<String, Integer> acceptedRows = new HashMap<>();
        Map<Long, StatusBot> statuses = new HashMap<>();
        Map<Long, Worker> workers = new HashMap<>();
        Map<Long, City> cities = new HashMap<>();
        List<Bot> botsToSave = new ArrayList<>();

        for (ImportedBotRow importedRow : importedRows) {
            String key = normalizedLogin(importedRow.login());
            if (origins.containsKey(key)) {
                duplicateRows.add(new DuplicateRow(importedRow.rowNumber(), importedRow.login(),
                        acceptedRows.containsKey(key) ? "DUPLICATE_IN_FILE" : "EXISTING_ACCOUNT"));
                acceptedRows.putIfAbsent(key, importedRow.rowNumber());
                continue;
            }

            try {
                StatusBot status = requiredStatus(statuses, importedRow.statusId(), importedRow.rowNumber());
                Worker worker = requiredWorker(workers, importedRow.workerId(), importedRow.rowNumber());
                City city = requiredCity(cities, importedRow.cityId(), importedRow.rowNumber());

                botsToSave.add(Bot.builder()
                        .login(importedRow.login())
                        .password(importedRow.password())
                        .fio(importedRow.fio())
                        .counter(importedRow.counter())
                        .active(importedRow.active())
                        .status(status)
                        .worker(worker)
                        .botCity(city)
                        .build());
                acceptedRows.put(key, importedRow.rowNumber());
                origins.put(key, new Origin(key, null, importedAt, sourceFile, importedRow.rowNumber()));
            } catch (RowImportException exception) {
                errors.add(exception.getMessage());
            }
        }

        int added = 0;
        if (!botsToSave.isEmpty()) {
            for (Bot savedBot : botsRepository.saveAll(botsToSave)) {
                added++;
                String key = normalizedLogin(savedBot.getLogin());
                Origin origin = new Origin(key, savedBot.getId(), importedAt, sourceFile, acceptedRows.get(key));
                originRepository.save(origin);
                origins.put(key, origin);
                auditImportedActiveValue(savedBot);
            }
        }

        List<BotImportDuplicate> duplicates = duplicateRows.stream().map(row -> {
            Origin origin = origins.get(normalizedLogin(row.login()));
            return new BotImportDuplicate(row.rowNumber(), row.login(), row.reason(), origin.botId(),
                    origin.firstImportedAt(), origin.sourceFile(), origin.sourceRow());
        }).toList();
        BotImportResult result = new BotImportResult(totalRows, added, duplicates.size(), errors.size(), errors,
                sourceFile, importedAt, duplicates, !duplicates.isEmpty());
        duplicateReportService.enqueue(result);
        return result;
    }

    private String sourceFileName(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank()) return null;
        name = name.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        if (name.length() > 255) throw badRequest("Имя файла не должно превышать 255 символов");
        return name;
    }

    private static String normalizedLogin(String login) {
        return login.trim().toLowerCase(Locale.ROOT);
    }

    private List<List<String>> readRows(MultipartFile file, String extension) {
        try {
            List<List<String>> rows = switch (extension) {
                case "xls", "xlsx" -> readWorkbookRows(file);
                case "csv", "tsv" -> readDelimitedRows(file);
                case "txt" -> readTextLines(file);
                default -> throw badRequest("Неизвестный формат файла аккаунтов");
            };
            fileUploadGuard.requireImportRowLimit(rows.size());
            return rows;
        } catch (IOException exception) {
            throw badRequest("Файл не удалось прочитать");
        }
    }

    private List<List<String>> readTextLines(MultipartFile file) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        decode(file.getBytes()).lines().forEach(line -> {
            fileUploadGuard.requireImportRowLimit(rows.size() + 1);
            rows.add(List.of(line));
        });
        return rows;
    }

    private List<List<String>> readWorkbookRows(MultipartFile file) throws IOException {
        try (InputStream inputStream = file.getInputStream();
             Workbook workbook = WorkbookFactory.create(inputStream)) {
            if (workbook.getNumberOfSheets() == 0) {
                return List.of();
            }

            Sheet sheet = workbook.getSheetAt(0);
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            List<List<String>> rows = new ArrayList<>();

            for (int rowIndex = 0; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null || row.getLastCellNum() < 0) {
                    rows.add(List.of());
                    continue;
                }

                List<String> values = new ArrayList<>();
                for (int cellIndex = 0; cellIndex < row.getLastCellNum(); cellIndex++) {
                    values.add(cleanCell(formatter.formatCellValue(row.getCell(cellIndex), evaluator)));
                }

                rows.add(values);
            }

            return rows;
        } catch (Exception exception) {
            throw badRequest("Excel-файл не удалось прочитать");
        }
    }

    private List<List<String>> readDelimitedRows(MultipartFile file) throws IOException {
        String text = decode(file.getBytes());
        char delimiter = detectDelimiter(text);
        return parseDelimitedRows(text, delimiter);
    }

    private List<List<String>> parseDelimitedRows(String text, char delimiter) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        int embeddedLineBreaks = 0;

        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);

            if (quoted) {
                if (current == '"') {
                    if (index + 1 < text.length() && text.charAt(index + 1) == '"') {
                        cell.append('"');
                        index++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(current);
                    if (current == '\r' || (current == '\n' && (index == 0 || text.charAt(index - 1) != '\r'))) {
                        embeddedLineBreaks++;
                    }
                }
                continue;
            }

            if (current == '"') {
                quoted = true;
            } else if (current == delimiter) {
                row.add(cleanCell(cell.toString()));
                cell.setLength(0);
            } else if (current == '\n' || current == '\r') {
                row.add(cleanCell(cell.toString()));
                cell.setLength(0);
                rows.add(row);
                // Preserve physical line numbers when a quoted CSV field spans several lines.
                for (int line = 0; line < embeddedLineBreaks; line++) rows.add(List.of());
                embeddedLineBreaks = 0;
                row = new ArrayList<>();
                if (current == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n') {
                    index++;
                }
            } else {
                cell.append(current);
            }
        }

        row.add(cleanCell(cell.toString()));
        if (hasContent(row)) {
            rows.add(row);
        }

        return rows;
    }

    private ImportedBotRow toImportedRow(
            List<String> row,
            boolean hasHeader,
            Map<String, Integer> headers,
            int rowNumber,
            Long cityOverrideId
    ) {
        String login = requiredValue(cell(row, hasHeader, headers, "bot_login", 0), "bot_login", rowNumber);
        if (login.length() > 45) throw rowError(rowNumber, "логин длиннее 45 символов (столбец bot_login)");
        String password = requiredValue(cell(row, hasHeader, headers, "bot_password", 1), "bot_password", rowNumber);
        String fio = cityOverrideId != null
                ? DEFAULT_FIO
                : valueOrDefault(cell(row, hasHeader, headers, "bot_fio", 2), DEFAULT_FIO);
        if (fio.length() > 50) throw rowError(rowNumber, "ФИО длиннее 50 символов (столбец bot_fio)");
        int counter = parseIntOrDefault(cell(row, hasHeader, headers, "bot_counter", 3), DEFAULT_COUNTER, "bot_counter", rowNumber);
        boolean active = parseBooleanOrDefault(cell(row, hasHeader, headers, "bot_active", 4), DEFAULT_ACTIVE, "bot_active", rowNumber);
        long statusId = parseLongOrDefault(cell(row, hasHeader, headers, "bot_status", 5), DEFAULT_STATUS_ID, "bot_status", rowNumber);
        long workerId = parseLongOrDefault(cell(row, hasHeader, headers, "bot_worker", 6), DEFAULT_WORKER_ID, "bot_worker", rowNumber);
        long cityId = cityOverrideId != null
                ? cityOverrideId
                : parseLongOrDefault(cell(row, hasHeader, headers, "bot_city_id", 7), DEFAULT_CITY_ID, "bot_city_id", rowNumber);

        if (counter < 0) {
            throw rowError(rowNumber, "счётчик публикаций не может быть меньше нуля (столбец bot_counter)");
        }

        return new ImportedBotRow(rowNumber, login, password, fio, counter, active, statusId, workerId, cityId);
    }

    private Long validCityOverrideId(Long cityId) {
        if (cityId == null) {
            return null;
        }
        if (cityId <= 0 || cityRepository.findById(cityId) == null) {
            throw badRequest("Город не найден");
        }
        return cityId;
    }

    private Map<String, Origin> findOrigins(List<ImportedBotRow> rows) {
        List<String> logins = rows.stream()
                .map(row -> normalizedLogin(row.login()))
                .distinct()
                .toList();
        Map<String, Origin> origins = new HashMap<>();

        for (int start = 0; start < logins.size(); start += LOGIN_CHUNK_SIZE) {
            int end = Math.min(start + LOGIN_CHUNK_SIZE, logins.size());
            List<String> chunk = logins.subList(start, end);
            originRepository.findOrigins(chunk).forEach(origin -> origins.put(origin.login(), origin));
            List<String> missing = chunk.stream().filter(login -> !origins.containsKey(login)).toList();
            if (!missing.isEmpty()) {
                for (Origin origin : originRepository.findExistingAccounts(missing)) {
                    origins.put(origin.login(), origin);
                    originRepository.save(origin);
                }
            }
        }

        return origins;
    }

    private StatusBot requiredStatus(Map<Long, StatusBot> cache, long id, int rowNumber) {
        if (!cache.containsKey(id)) {
            cache.put(id, statusBotRepository.findById(id).orElse(null));
        }

        StatusBot status = cache.get(id);
        if (status == null) {
            throw rowError(rowNumber, "статус аккаунта не найден: " + id);
        }
        return status;
    }

    private Worker requiredWorker(Map<Long, Worker> cache, long id, int rowNumber) {
        if (!cache.containsKey(id)) {
            cache.put(id, workerRepository.findById(id).orElse(null));
        }

        Worker worker = cache.get(id);
        if (worker == null) {
            throw rowError(rowNumber, "владелец аккаунта не найден: " + id);
        }
        return worker;
    }

    private City requiredCity(Map<Long, City> cache, long id, int rowNumber) {
        if (!cache.containsKey(id)) {
            cache.put(id, cityRepository.findById(id));
        }

        City city = cache.get(id);
        if (city == null) {
            throw rowError(rowNumber, "город аккаунта не найден: " + id);
        }
        return city;
    }

    private boolean hasHeader(List<String> row) {
        Set<String> normalizedHeaders = new HashSet<>();
        for (String value : row) {
            String canonical = HEADER_ALIASES.get(normalizeHeader(value));
            if (canonical != null) {
                normalizedHeaders.add(canonical);
            }
        }
        return normalizedHeaders.contains("bot_login") && normalizedHeaders.contains("bot_password");
    }

    private Map<String, Integer> headerIndexes(List<String> row) {
        Map<String, Integer> headers = new LinkedHashMap<>();
        for (int index = 0; index < row.size(); index++) {
            String canonical = HEADER_ALIASES.get(normalizeHeader(row.get(index)));
            if (canonical != null) {
                headers.putIfAbsent(canonical, index);
            }
        }
        return headers;
    }

    private String cell(List<String> row, boolean hasHeader, Map<String, Integer> headers, String header, int fallbackIndex) {
        int index = fallbackIndex;
        if (hasHeader) {
            Integer headerIndex = headers.get(header);
            if (headerIndex == null) {
                return "";
            }
            index = headerIndex;
        }

        if (index < 0 || index >= row.size()) {
            return "";
        }
        return row.get(index);
    }

    /** The owner's word for an import column; messages name both, so the file can be fixed without guessing. */
    private static String columnLabel(String field) {
        return switch (field) {
            case "bot_login" -> "логин";
            case "bot_password" -> "пароль";
            case "bot_fio" -> "ФИО";
            case "bot_counter" -> "счётчик публикаций";
            case "bot_active" -> "признак активности";
            case "bot_status" -> "статус";
            case "bot_worker" -> "владелец";
            case "bot_city_id" -> "город";
            default -> field;
        };
    }

    private String requiredValue(String value, String field, int rowNumber) {
        if (value.isBlank()) {
            throw rowError(rowNumber, "не заполнен " + columnLabel(field) + " (столбец " + field + ")");
        }
        return value;
    }

    private String valueOrDefault(String value, String defaultValue) {
        String result = cleanCell(value);
        return result.isBlank() ? defaultValue : result;
    }

    private int parseIntOrDefault(String value, int defaultValue, String field, int rowNumber) {
        String result = cleanCell(value);
        if (result.isBlank()) {
            return defaultValue;
        }

        Long longValue = parseWholeNumber(result);
        if (longValue == null || longValue < Integer.MIN_VALUE || longValue > Integer.MAX_VALUE) {
            throw rowError(rowNumber, columnLabel(field) + " должен быть целым числом (столбец " + field + ")");
        }
        return longValue.intValue();
    }

    private long parseLongOrDefault(String value, long defaultValue, String field, int rowNumber) {
        String result = cleanCell(value);
        if (result.isBlank()) {
            return defaultValue;
        }

        Long longValue = parseWholeNumber(result);
        if (longValue == null) {
            throw rowError(rowNumber, columnLabel(field) + " должен быть целым числом (столбец " + field + ")");
        }
        return longValue;
    }

    private boolean parseBooleanOrDefault(String value, boolean defaultValue, String field, int rowNumber) {
        String result = cleanCell(value);
        if (result.isBlank()) {
            return defaultValue;
        }

        String normalized = result.toLowerCase(Locale.ROOT);
        if (Set.of("1", "true", "yes", "y", "on", "да", "активен").contains(normalized)) {
            return true;
        }
        if (Set.of("0", "false", "no", "n", "off", "нет", "выключен").contains(normalized)) {
            return false;
        }

        Long numeric = parseWholeNumber(result);
        if (numeric != null) {
            return numeric != 0;
        }

        throw rowError(rowNumber, columnLabel(field) + ": укажите 1/0 или true/false (столбец " + field + ")");
    }

    private Long parseWholeNumber(String value) {
        String normalized = value.trim()
                .replace("\u00A0", "")
                .replace(" ", "")
                .replace(',', '.');

        try {
            return Long.parseLong(normalized);
        } catch (NumberFormatException ignored) {
            try {
                BigDecimal decimal = new BigDecimal(normalized);
                BigDecimal rounded = decimal.setScale(0, RoundingMode.UNNECESSARY);
                return rounded.longValueExact();
            } catch (ArithmeticException | NumberFormatException exception) {
                return null;
            }
        }
    }

    private boolean hasContent(List<String> row) {
        return row.stream().anyMatch(value -> !cleanCell(value).isBlank());
    }

    private String cleanCell(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\uFEFF", "").trim();
    }

    private String normalizeHeader(String value) {
        return cleanCell(value)
                .toLowerCase(Locale.ROOT)
                .replace('-', '_')
                .replace(' ', '_');
    }

    private String decode(byte[] bytes) {
        try {
            String text = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException exception) {
            return Charset.forName("windows-1251").decode(ByteBuffer.wrap(bytes)).toString();
        }
    }

    private char detectDelimiter(String text) {
        int semicolons = 0;
        int commas = 0;
        int tabs = 0;
        boolean quoted = false;
        int lines = 0;

        for (int index = 0; index < text.length() && lines < 6; index++) {
            char current = text.charAt(index);
            if (current == '"') {
                quoted = !quoted;
            } else if (!quoted) {
                if (current == ';') {
                    semicolons++;
                } else if (current == ',') {
                    commas++;
                } else if (current == '\t') {
                    tabs++;
                } else if (current == '\n') {
                    lines++;
                }
            }
        }

        if (tabs > semicolons && tabs > commas) {
            return '\t';
        }
        return semicolons >= commas ? ';' : ',';
    }

    private List<String> textPair(String raw, int rowNumber) {
        String line = raw.stripLeading();
        int end = 0;
        while (end < line.length() && line.charAt(end) != ':' && !isPairSpace(line.charAt(end))) {
            end++;
        }
        if (end == line.length()) {
            throw rowError(rowNumber, "разделите логин и пароль двоеточием, пробелом или табуляцией");
        }
        // Accept padding before a colon. Everything after it is literal, including spaces.
        // In whitespace pairs the first run separates the fields, even if the password contains ':'.
        int start = end;
        while (start < line.length() && isPairSpace(line.charAt(start))) {
            start++;
        }
        if (start < line.length() && line.charAt(start) == ':') {
            start++;
        }
        return List.of(line.substring(0, end), line.substring(start));
    }

    private boolean isPairSpace(char ch) {
        return ch == ' ' || ch == '\t';
    }

    private RowImportException rowError(int rowNumber, String message) {
        return new RowImportException("Строка " + rowNumber + ": " + message);
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private void auditImportedActiveValue(Bot bot) {
        if (bot == null || bot.getId() == null) {
            return;
        }

        businessAuditService.recordSafely(
                "bot_active_changed",
                "bot",
                bot.getId(),
                null,
                null,
                null,
                bot.isActive(),
                "bot import initial active value"
        );
    }

    public record BotImportResult(
            int totalRows,
            int added,
            int skippedDuplicates,
            int skippedInvalid,
            List<String> errors,
            String sourceFileName,
            LocalDateTime importedAt,
            List<BotImportDuplicate> duplicates,
            boolean duplicateReportQueued
    ) {
    }

    public record BotImportDuplicate(int rowNumber, String login, String reason, Long originalBotId,
                                     LocalDateTime originalImportedAt, String originalFileName,
                                     Integer originalRowNumber) {}

    private record DuplicateRow(int rowNumber, String login, String reason) {}

    private record ImportedBotRow(
            int rowNumber,
            String login,
            String password,
            String fio,
            int counter,
            boolean active,
            long statusId,
            long workerId,
            long cityId
    ) {
    }

    private static class RowImportException extends RuntimeException {
        private RowImportException(String message) {
            super(message);
        }
    }
}
