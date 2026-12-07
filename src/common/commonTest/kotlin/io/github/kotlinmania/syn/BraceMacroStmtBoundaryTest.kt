package io.github.kotlinmania.syn

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies upstream `syn/src/stmt.rs` (`parse_stmt`) brace-delimited macro statement boundaries
 * while preserving valid expression-position and `.`/`?` continuation forms.
 */
class BraceMacroStmtBoundaryTest {
    private fun parseBlockStmts(source: String): List<Stmt> {
        val block = parseStr(BlockParse::parse, source).getOrThrow()
        val reparsed = parseStr(BlockParse::parse, block.toTokenStream().toString()).getOrThrow()
        assertEquals(
            block.stmts.size,
            reparsed.stmts.size,
            "Round-trip statement count mismatch for block: $source",
        )
        return block.stmts
    }

    @Test
    fun braceMacroTerminatesBeforeTupleDerefDerefAssignArrayAndRange() {
        // Following tuple: `{ cfg_select! { _ => {} } (a, b) }`
        val tupleStmts = parseBlockStmts("{ cfg_select! { _ => {} } (a, b) }")
        assertEquals(2, tupleStmts.size)
        val tupleMac = assertIs<Stmt.MacroStmt>(tupleStmts[0])
        assertNull(tupleMac.semiToken)
        assertTrue(tupleMac.mac.isBrace())
        val tupleExpr = assertIs<Stmt.ExprStmt>(tupleStmts[1])
        assertNull(tupleExpr.semiToken)
        assertIs<Expr.Tuple>(tupleExpr.expr)

        // Following dereference: `{ cfg_select! { _ => {} } *ptr }`
        val derefStmts = parseBlockStmts("{ cfg_select! { _ => {} } *ptr }")
        assertEquals(2, derefStmts.size)
        assertIs<Stmt.MacroStmt>(derefStmts[0])
        val derefExpr = assertIs<Stmt.ExprStmt>(derefStmts[1])
        val unary = assertIs<Expr.Unary>(derefExpr.expr)
        assertIs<UnOp.Deref>(unary.op)

        // Following deref-assign: `{ cfg_select! { _ => {} } *ptr = 1; }`
        val derefAssignStmts = parseBlockStmts("{ cfg_select! { _ => {} } *ptr = 1; }")
        assertEquals(2, derefAssignStmts.size)
        assertIs<Stmt.MacroStmt>(derefAssignStmts[0])
        val assignStmt = assertIs<Stmt.ExprStmt>(derefAssignStmts[1])
        assertNotNull(assignStmt.semiToken)
        val assign = assertIs<Expr.Assign>(assignStmt.expr)
        assertIs<Expr.Unary>(assign.left)

        // Following array/bracket: `{ foo! { x } [1, 2] }`
        val arrayStmts = parseBlockStmts("{ foo! { x } [1, 2] }")
        assertEquals(2, arrayStmts.size)
        assertIs<Stmt.MacroStmt>(arrayStmts[0])
        val arrayStmt = assertIs<Stmt.ExprStmt>(arrayStmts[1])
        assertIs<Expr.Array>(arrayStmt.expr)

        // Following range `..`: `{ foo! { x } .. }` (must NOT be mistaken for `.` field access)
        val rangeStmts = parseBlockStmts("{ foo! { x } .. }")
        assertEquals(2, rangeStmts.size)
        assertIs<Stmt.MacroStmt>(rangeStmts[0])
        val rangeStmt = assertIs<Stmt.ExprStmt>(rangeStmts[1])
        assertIs<Expr.Range>(rangeStmt.expr)
    }

    @Test
    fun braceMacroPathQualifiedOuterAttrsOptionalSemiAndItemMacroInBlock() {
        // Path-qualified (`core::cfg_select!`) + leading-colon (`::core::cfg_select!`)
        val qualStmts = parseBlockStmts("{ core::cfg_select! { _ => {} } (a, b) }")
        assertEquals(2, qualStmts.size)
        val qualMac = assertIs<Stmt.MacroStmt>(qualStmts[0])
        assertEquals(
            listOf("core", "cfg_select"),
            qualMac.mac.path.segments
                .toList()
                .map { it.ident.toString() },
        )
        assertIs<Expr.Tuple>(assertIs<Stmt.ExprStmt>(qualStmts[1]).expr)

        val rootQualStmts = parseBlockStmts("{ ::core::cfg_select! { _ => {} } *x }")
        assertEquals(2, rootQualStmts.size)
        val rootMac = assertIs<Stmt.MacroStmt>(rootQualStmts[0])
        assertNotNull(rootMac.mac.path.leadingColon)
        assertEquals(
            listOf("core", "cfg_select"),
            rootMac.mac.path.segments
                .toList()
                .map { it.ident.toString() },
        )
        assertIs<Expr.Unary>(assertIs<Stmt.ExprStmt>(rootQualStmts[1]).expr)

        // Outer attributes retained on Stmt.MacroStmt
        val attrStmts = parseBlockStmts("{ #[cfg(unix)] foo! { x } *x }")
        assertEquals(2, attrStmts.size)
        val attrMac = assertIs<Stmt.MacroStmt>(attrStmts[0])
        assertEquals(1, attrMac.attrs.size)
        assertTrue(
            attrMac.attrs
                .single()
                .path()
                .isIdent("cfg"),
        )
        assertIs<Expr.Unary>(assertIs<Stmt.ExprStmt>(attrStmts[1]).expr)

        // Optional trailing semicolon consumed on Stmt.MacroStmt
        val semiStmts = parseBlockStmts("{ foo! { x }; (a, b) }")
        assertEquals(2, semiStmts.size)
        val semiMac = assertIs<Stmt.MacroStmt>(semiStmts[0])
        assertNotNull(semiMac.semiToken)
        assertIs<Expr.Tuple>(assertIs<Stmt.ExprStmt>(semiStmts[1]).expr)

        // Item macros inside a block stay Stmt.ItemStmt(Item.Macro)
        val rulesStmts = parseBlockStmts("{ macro_rules! m { () => {}; } (a, b) }")
        assertEquals(2, rulesStmts.size)
        val rulesItem = assertIs<Stmt.ItemStmt>(rulesStmts[0])
        assertIs<Item.Macro>(rulesItem.item)
        assertIs<Expr.Tuple>(assertIs<Stmt.ExprStmt>(rulesStmts[1]).expr)

        val namedMacStmts = parseBlockStmts("{ #[cfg(unix)] foo! bar {} *x }")
        assertEquals(2, namedMacStmts.size)
        val namedItem = assertIs<Item.Macro>(assertIs<Stmt.ItemStmt>(namedMacStmts[0]).item)
        assertEquals("bar", namedItem.ident.toString())
        assertEquals(1, namedItem.attrs.size)
        assertIs<Expr.Unary>(assertIs<Stmt.ExprStmt>(namedMacStmts[1]).expr)
    }

    @Test
    fun statementPositionDotQuestionAndParenBracketMacrosContinueAsSingleExpr() {
        // `{ foo! { x }.bar(); }` -> 1 Stmt.ExprStmt(Expr.MethodCall)
        val methodStmts = parseBlockStmts("{ foo! { x }.bar(); }")
        assertEquals(1, methodStmts.size)
        val methodStmt = assertIs<Stmt.ExprStmt>(methodStmts[0])
        assertNotNull(methodStmt.semiToken)
        val methodCall = assertIs<Expr.MethodCall>(methodStmt.expr)
        assertIs<Expr.Macro>(methodCall.receiver)

        // `{ foo! { x }?; }` -> 1 Stmt.ExprStmt(Expr.Try)
        val tryStmts = parseBlockStmts("{ foo! { x }?; }")
        assertEquals(1, tryStmts.size)
        val tryStmt = assertIs<Stmt.ExprStmt>(tryStmts[0])
        assertNotNull(tryStmt.semiToken)
        val tryExpr = assertIs<Expr.Try>(tryStmt.expr)
        assertIs<Expr.Macro>(tryExpr.expr)

        // `{ foo! { x }.bar() + 1 }` -> 1 Stmt.ExprStmt(Expr.Binary)
        val methodPlusStmts = parseBlockStmts("{ foo! { x }.bar() + 1 }")
        assertEquals(1, methodPlusStmts.size)
        val methodPlus = assertIs<Expr.Binary>(assertIs<Stmt.ExprStmt>(methodPlusStmts[0]).expr)
        assertIs<Expr.MethodCall>(methodPlus.left)

        // `{ foo! { x }?.field }` -> 1 Stmt.ExprStmt(Expr.Field)
        val tryFieldStmts = parseBlockStmts("{ foo! { x }?.field }")
        assertEquals(1, tryFieldStmts.size)
        val tryField = assertIs<Expr.Field>(assertIs<Stmt.ExprStmt>(tryFieldStmts[0]).expr)
        assertIs<Expr.Try>(tryField.base)

        // `{ #[attr] foo! { x }.bar(); }` -> 1 Stmt.ExprStmt(Expr.MethodCall) with #[attr] preserved
        val attrMethodStmts = parseBlockStmts("{ #[attr] foo! { x }.bar(); }")
        assertEquals(1, attrMethodStmts.size)
        val attrMethodCall = assertIs<Expr.MethodCall>(assertIs<Stmt.ExprStmt>(attrMethodStmts[0]).expr)
        val hasAttr =
            attrMethodCall.attrs.any { it.path().isIdent("attr") } ||
                (attrMethodCall.receiver as? Expr.Macro)?.attrs?.any { it.path().isIdent("attr") } == true
        assertTrue(hasAttr, "Expected #[attr] preserved on statement-position brace macro method call")

        // Statement-position paren & bracket macros continue as expressions
        val parenBinStmts = parseBlockStmts("{ foo!(a, b) * 2 }")
        assertEquals(1, parenBinStmts.size)
        val parenBin = assertIs<Expr.Binary>(assertIs<Stmt.ExprStmt>(parenBinStmts[0]).expr)
        assertIs<Expr.Macro>(parenBin.left)

        val bracketBinStmts = parseBlockStmts("{ foo![a, b] + 1 }")
        assertEquals(1, bracketBinStmts.size)
        val bracketBin = assertIs<Expr.Binary>(assertIs<Stmt.ExprStmt>(bracketBinStmts[0]).expr)
        assertIs<Expr.Macro>(bracketBin.left)
    }

    @Test
    fun expressionPositionBraceMacrosContinueWithCallBinaryIndexDotAndQuestion() {
        // `let` initializers
        val letCall = assertIs<Stmt.Local>(parseBlockStmts("{ let x = foo! { a }(b, c); }").single())
        assertIs<Expr.Call>(letCall.init!!.expr)

        val letMul = assertIs<Stmt.Local>(parseBlockStmts("{ let x = foo! { a } * 2; }").single())
        assertIs<Expr.Binary>(letMul.init!!.expr)

        val letIdx = assertIs<Stmt.Local>(parseBlockStmts("{ let x = foo! { a }[0]; }").single())
        assertIs<Expr.Index>(letIdx.init!!.expr)

        val letAdd = assertIs<Stmt.Local>(parseBlockStmts("{ let x = foo! { a } + 1; }").single())
        assertIs<Expr.Binary>(letAdd.init!!.expr)

        val letDot = assertIs<Stmt.Local>(parseBlockStmts("{ let x = foo! { a }.bar(); }").single())
        assertIs<Expr.MethodCall>(letDot.init!!.expr)

        val letTry = assertIs<Stmt.Local>(parseBlockStmts("{ let x = foo! { a }?; }").single())
        assertIs<Expr.Try>(letTry.init!!.expr)

        // Direct ExprParse in expression position
        assertIs<Expr.Call>(parseStr(ExprParse::parse, "foo! { a }(b, c)").getOrThrow())
        assertIs<Expr.Binary>(parseStr(ExprParse::parse, "foo! { a } * 2").getOrThrow())
        assertIs<Expr.Index>(parseStr(ExprParse::parse, "foo! { a }[0]").getOrThrow())

        // Match arm expression position
        val matchExpr =
            assertIs<Expr.Match>(
                parseStr(
                    ExprParse::parse,
                    "match v { _ => foo! { a } * 2, _ => foo! { a }(b), }",
                ).getOrThrow(),
            )
        assertEquals(2, matchExpr.arms.size)
        assertIs<Expr.Binary>(matchExpr.arms[0].body)
        assertIs<Expr.Call>(matchExpr.arms[1].body)
    }
}
