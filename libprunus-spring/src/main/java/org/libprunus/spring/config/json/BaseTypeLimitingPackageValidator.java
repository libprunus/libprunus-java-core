package org.libprunus.spring.config.json;

import java.util.List;
import tools.jackson.databind.DatabindContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import tools.jackson.databind.jsontype.DefaultBaseTypeLimitingValidator;
import tools.jackson.databind.jsontype.PolymorphicTypeValidator;

/** Keeps Jackson's base-type limiting and also restricts subtypes to allow-listed packages;
 * a bare subtype allow-list would drop the base-type defense. */
final class BaseTypeLimitingPackageValidator extends PolymorphicTypeValidator.Base {

    private final PolymorphicTypeValidator baseTypeLimit = new DefaultBaseTypeLimitingValidator();
    private final PolymorphicTypeValidator packageAllowList;

    BaseTypeLimitingPackageValidator(List<String> allowedPackages) {
        var allowList = BasicPolymorphicTypeValidator.builder();
        for (String allowedPackage : allowedPackages) {
            // A package prefix must end at a package boundary.
            var prefix = allowedPackage.endsWith(".") ? allowedPackage : allowedPackage + ".";
            allowList.allowIfSubType(prefix);
        }
        this.packageAllowList = allowList.build();
    }

    @Override
    public Validity validateBaseType(DatabindContext context, JavaType baseType) {
        return baseTypeLimit.validateBaseType(context, baseType);
    }

    @Override
    public Validity validateSubClassName(DatabindContext context, JavaType baseType, String subClassName) {
        return packageAllowList.validateSubClassName(context, baseType, subClassName);
    }

    @Override
    public Validity validateSubType(DatabindContext context, JavaType baseType, JavaType subType) {
        return packageAllowList.validateSubType(context, baseType, subType);
    }
}
