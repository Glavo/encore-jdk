# Encore JDK API Extensions

Encore JDK provides extension APIs under the `jdk.encore.*` package namespace for platform capabilities that cannot be expressed through standard Java SE APIs alone.

## `jdk.encore.foreign.ExtendedLinkerOptions`

- **Module**: `java.base`
- **Since**: Encore JDK 25

Provides additional `java.lang.foreign.Linker.Option` instances for foreign function calls.

### `stdcall()`

```java
public static Linker.Option stdcall()
```

Selects the Windows `__stdcall` calling convention for a downcall (`Linker.downcallHandle`) or upcall (`Linker.upcallStub`).

#### Motivation

On 32-bit Windows (`x86`), Win32 APIs and many native callbacks use the `__stdcall` calling convention (callee-cleaned stack), whereas `Linker.nativeLinker()` defaults to the platform C calling convention (`__cdecl`). Accepting `stdcall()` on 64-bit Windows platforms as well lets Windows FFM bindings be written uniformly without branching on CPU architecture.

#### Platform Behavior

| Platform / ABI | Behavior |
| --- | --- |
| Windows x86 (32-bit) | Uses the `__stdcall` calling convention (callee removes arguments from the stack) for both downcalls and upcalls. |
| Windows x64 / Windows AArch64 | Accepted; uses the standard platform calling convention. |
| Other ABIs (Linux, macOS, fallback linker, etc.) | Rejected with `IllegalArgumentException` when linking. |

#### Constraints

- **Variadic functions**: Combining `ExtendedLinkerOptions.stdcall()` with `Linker.Option.firstVariadicArg(...)` throws `IllegalArgumentException` when linking.
- **Duplicate options**: Passing `ExtendedLinkerOptions.stdcall()` more than once in the same call throws `IllegalArgumentException`.

#### Usage

Direct usage when targeting Encore JDK:

```java
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import jdk.encore.foreign.ExtendedLinkerOptions;

import static java.lang.foreign.ValueLayout.JAVA_INT;

Linker linker = Linker.nativeLinker();
Linker.Option stdcall = ExtendedLinkerOptions.stdcall();

try (Arena arena = Arena.ofConfined()) {
    SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32.dll", arena);
    MethodHandle getCurrentProcessId = linker.downcallHandle(
            kernel32.findOrThrow("GetCurrentProcessId"),
            FunctionDescriptor.of(JAVA_INT),
            stdcall
    );
    int pid = (int) getCurrentProcessId.invokeExact();
}
```

The same option can be passed to `Linker.upcallStub(...)` for native callbacks that expect `__stdcall`:

```java
MemorySegment stub = linker.upcallStub(callbackHandle, callbackDescriptor, arena, stdcall);
```

#### Portability Across JDKs

Because `jdk.encore.foreign.ExtendedLinkerOptions` is only available on Encore JDK, libraries that also run on standard OpenJDK distributions can avoid a compile-time dependency on it by resolving the option at runtime on 32-bit Windows:

```java
import java.lang.foreign.Linker;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

static Linker.Option[] windowsStdcallOptions() {
    if (ValueLayout.ADDRESS.byteSize() != 4) {
        return new Linker.Option[0];
    }
    try {
        Class<?> optionsClass = Class.forName("jdk.encore.foreign.ExtendedLinkerOptions");
        Linker.Option stdcall = (Linker.Option) MethodHandles.publicLookup()
                .findStatic(optionsClass, "stdcall", MethodType.methodType(Linker.Option.class))
                .invokeExact();
        return new Linker.Option[] { stdcall };
    } catch (ClassNotFoundException e) {
        throw new UnsupportedOperationException(
                "32-bit Windows __stdcall requires Encore JDK (jdk.encore.foreign.ExtendedLinkerOptions)", e);
    } catch (Throwable e) {
        throw new LinkageError("Failed to resolve ExtendedLinkerOptions.stdcall()", e);
    }
}
```
