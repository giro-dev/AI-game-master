package dev.agiro.masterserver;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** Needs PostgreSQL and OpenSearch; a real port because the WebSocket container requires Tomcat. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MasterServerApplicationTests {

    @Test
    void contextLoads() {
    }

}
