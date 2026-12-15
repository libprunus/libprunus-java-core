package org.libprunus.buildguard.rule;

import org.libprunus.buildguard.source.InputNode;

public interface IndexedStaticCheck extends StaticCheck {

    void inspect(InputNode node, CheckContext context, FindingSink sink);

    void finish(SettlementContext context, FindingSink sink);
}
