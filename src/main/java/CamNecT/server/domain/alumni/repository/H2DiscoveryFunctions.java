package CamNecT.server.domain.alumni.repository;

import org.hibernate.boot.model.FunctionContributions;
import org.hibernate.boot.model.FunctionContributor;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.type.StandardBasicTypes;

// MySQL registers md5 natively. Use the equivalent UTF-8 digest in local H2 databases.
public class H2DiscoveryFunctions implements FunctionContributor {
    @Override
    public void contributeFunctions(FunctionContributions functions) {
        if (functions.getDialect() instanceof H2Dialect) {
            var stringType = functions.getTypeConfiguration().getBasicTypeRegistry().resolve(StandardBasicTypes.STRING);
            functions.getFunctionRegistry().registerPattern("md5",
                    "lower(rawtohex(hash('MD5', stringtoutf8(?1))))", stringType);
        }
    }
}
