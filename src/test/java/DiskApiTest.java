import io.github.cdimascio.dotenv.Dotenv;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.net.URLEncoder;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

// Тесты для проверки Яндекс.Диск
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class DiskApiTest {

    private static String token;            // токен доступа, берем из .env
    private final String API_URL = "https://cloud-api.yandex.net/v1/disk/resources";
    private final HttpClient client = HttpClient.newHttpClient();

    // Уникальные имена, для того чтобы тесты не конфликтовали между собой
    private static final String folderName = "TestFolder_" + UUID.randomUUID().toString().substring(0, 5);
    private static final String fileName = "myfile.txt";

    @BeforeAll
    static void setup() {
        // подгружаем .env файл с токеном "MY_OAUTH_TOKEN"
        token = Dotenv.load().get("MY_OAUTH_TOKEN");
        if (token == null) fail("Токен не найден в .env");
    }

    @Test @Order(1)
    @DisplayName("Создание папки через PUT")
    void createFolderTest() throws Exception {
        // отправляем PUT запрос на создание папки
        var response = sendRequest(API_URL + "?path=" + encode(folderName), "PUT");
        assertEquals(201, response.statusCode());   // 201 - Created
    }

    @Test @Order(2)
    @DisplayName("Загрузка файла (сначала получаем ссылку, потом PUT)")
    void uploadFileTest() throws Exception {
        // запрашиваем URL для загрузки
        var linkResponse = sendRequest(API_URL + "/upload?path=" + encode(folderName + "/" + fileName), "GET");
        JSONObject json = new JSONObject(linkResponse.body());
        String uploadUrl = json.getString("href");

        // отправляем файл по полученной ссылке
        var uploadReq = HttpRequest.newBuilder().uri(URI.create(uploadUrl))
                .PUT(HttpRequest.BodyPublishers.ofString("Hello Yandex")).build();
        var uploadResp = client.send(uploadReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(201, uploadResp.statusCode());
    }

    @Test @Order(3)
    @DisplayName("Копирование папки (асинхронное)")
    void copyFolderTest() throws Exception {
        String dest = folderName + "_copy";
        var response = sendRequest(API_URL + "/copy?from=" + encode(folderName) + "&path=" + encode(dest), "POST");

        // если папка непустая, API может вернуть 202 и ссылку на операцию
        handleAsync(response);

        // проверяем, что копия создалась
        var check = sendRequest(API_URL + "?path=" + encode(dest), "GET");
        assertEquals(200, check.statusCode());
    }

    @Test @Order(4)
    @DisplayName("Удаление и проверка 404")
    void deleteTest() throws Exception {
        // удаляем исходную папку и копию
        sendRequest(API_URL + "?path=" + encode(folderName), "DELETE");
        sendRequest(API_URL + "?path=" + encode(folderName + "_copy"), "DELETE");

        // небольшая пауза, чтобы сервер успел обработать удаление
        Thread.sleep(1500);

        // проверяем, что папка действительно удалена (должна быть 404)
        var check = sendRequest(API_URL + "?path=" + encode(folderName), "GET");
        assertEquals(404, check.statusCode());
    }

    // Вспомогательные функции

    // обработка асинхронного ответа (202)
    private void handleAsync(HttpResponse<String> response) throws Exception {
        if (response.statusCode() == 202) {
            // из ответа берем ссылку на операцию
            String opUrl = new JSONObject(response.body()).getString("href");
            // опрашиваем до 5 раз с интервалом 1 секунда
            for (int i = 0; i < 5; i++) {
                var statusRes = sendRequest(opUrl, "GET");
                String status = new JSONObject(statusRes.body()).getString("status");
                if ("success".equals(status)) return;
                Thread.sleep(1000);
            }
            fail("Операция не завершилась вовремя");
        } else {
            // если ответ не 202, то ожидаем 201
            assertEquals(201, response.statusCode());
        }
    }

    // кодирование строки для URL (заменяет пробелы и т.п)
    private String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    // универсальный метод чтобы для отправки запросов
    private HttpResponse<String> sendRequest(String url, String method) throws Exception {
        var builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "OAuth " + token)
                .header("Accept", "application/json");

        switch (method) {
            case "PUT": builder.PUT(HttpRequest.BodyPublishers.noBody()); break;
            case "POST": builder.POST(HttpRequest.BodyPublishers.noBody()); break;
            case "DELETE": builder.DELETE(); break;
            default: builder.GET(); break;
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}