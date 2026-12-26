package io.github.meteefilm.gebira.processor;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;

final class Packages {
    private Packages() {}

    static String base(ProcessingEnvironment env, TypeElement... types) {
        String configured = env.getOptions().get("gebira.basePackage");
        if (configured != null) {
            if (!SourceVersion.isName(configured)) {
                throw new IllegalArgumentException("Invalid gebira.basePackage: " + configured);
            }
            return configured;
        }
        for (var type : types) {
            String name = type.getQualifiedName().toString();
            for (String segment : new String[]{".backend.hb.service.", ".backend.hb.entity."}) {
                int cut = name.indexOf(segment);
                if (cut > 0) return name.substring(0, cut);
            }
        }
        String fallback = env.getElementUtils().getPackageOf(types[0]).getQualifiedName().toString();
        return fallback.isEmpty() ? "gebira.generated" : fallback;
    }
}
