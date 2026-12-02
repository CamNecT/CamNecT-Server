package CamNecT.server.global.common.util;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class StringListConverterTest {
    private final StringListConverter converter = new StringListConverter();

    @Test
    void preservesBoundariesAndReadsHistoricalValues() {
        for (var values : List.of(List.of("기획, 개발"), List.of("~pl:j:원문", "Java"), List.of("기획", "개발"))) {
            assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(values))).isEqualTo(values);
        }
        assertThat(converter.convertToEntityAttribute("기획,개발")).containsExactly("기획", "개발");
        assertThat(converter.convertToEntityAttribute("~pl:l:~pl:j:원문,Java")).containsExactly("~pl:j:원문", "Java");
    }
}
