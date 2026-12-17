package com.quinyx.free;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// Starts the MySQL container from docker-compose.yml, so Docker must be running.
@SpringBootTest(properties = "spring.docker.compose.skip.in-tests=false")
class QuinyxFreeApplicationTests {

    @Test
    void contextLoads() {
    }
}
