package io.github.meteefilm.gebira.plugin

import com.intellij.psi.*

object SchemaReader {
    fun read(entity: PsiClass): Schema {
        fun resolve(name: String): AnnotationSchema {
            val cls = JavaPsiFacade.getInstance(entity.project).findClass(name, entity.resolveScope)
            require(cls != null && cls.isAnnotationType) { "Cannot resolve @$name. Reload project dependencies and try again." }
            return parse(cls)
        }
        return Schema(resolve(SERVICE_ANNOTATION), resolve(LIST_ANNOTATION))
    }

    fun parse(cls: PsiClass): AnnotationSchema {
        val methods = cls.methods.filterIsInstance<PsiAnnotationMethod>()
        val enums = mutableMapOf<String, EnumSpec>()
        val defaults = methods.associate { method ->
            val component = (method.returnType as? PsiArrayType)?.componentType
            val type = (component as? PsiClassType)?.resolve()
            if (type?.isEnum == true) {
                enums[method.name] = EnumSpec(requireNotNull(type.qualifiedName), type.fields.filterIsInstance<PsiEnumConstant>().map { it.name })
            }
            method.name to method.defaultValue?.let(::values)
        }
        return AnnotationSchema(requireNotNull(cls.qualifiedName), defaults, enums)
    }

    fun values(value: PsiAnnotationMemberValue): List<String> {
        val items = (value as? PsiArrayInitializerMemberValue)?.initializers?.toList() ?: listOf(value)
        return items.map { item ->
            when (item) {
                is PsiLiteralExpression -> item.value?.toString().orEmpty()
                is PsiClassObjectAccessExpression -> item.operand.type.canonicalText + ".class"
                is PsiReferenceExpression -> (item.resolve() as? PsiEnumConstant)?.name
                    ?: JavaPsiFacade.getInstance(item.project).constantEvaluationHelper.computeConstantExpression(item)?.toString()
                    ?: item.text
                else -> item.text
            }
        }
    }

    fun actual(annotation: PsiAnnotation?, schema: AnnotationSchema): Map<String, List<String>> =
        schema.defaults.mapValues { (key, value) ->
            annotation?.findDeclaredAttributeValue(key)?.let(::values) ?: value.orEmpty()
        }
}
