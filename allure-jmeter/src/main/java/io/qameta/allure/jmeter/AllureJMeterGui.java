/*
 *  Copyright 2016-2026 Qameta Software Inc
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package io.qameta.allure.jmeter;

import org.apache.jmeter.testelement.TestElement;
import org.apache.jmeter.visualizers.gui.AbstractListenerGui;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;

import java.awt.BorderLayout;

/** Listener menu entry and optional scenario path for this scope. */
public final class AllureJMeterGui extends AbstractListenerGui {
    private static final long serialVersionUID = 1L;

    private final JTextField path = new JTextField(24);

    /** Creates the scope editor. */
    public AllureJMeterGui() {
        setLayout(new BorderLayout());
        setBorder(makeBorder());
        add(makeTitlePanel(), BorderLayout.NORTH);

        final JPanel panel = new JPanel();
        final JLabel label = new JLabel("Scenario path");
        label.setLabelFor(path);
        panel.add(label);
        panel.add(path);

        add(panel, BorderLayout.CENTER);
    }

    @Override
    public String getStaticLabel() {
        return "Allure Report";
    }

    @Override
    public String getLabelResource() {
        return "";
    }

    @Override
    public TestElement createTestElement() {
        final AllureJMeter listener = new AllureJMeter();
        modifyTestElement(listener);
        return listener;
    }

    @Override
    public void modifyTestElement(final TestElement element) {
        configureTestElement(element);
        element.setProperty(AllureJMeter.SCENARIO_PATH, path.getText());
    }

    @Override
    public void configure(final TestElement element) {
        super.configure(element);
        path.setText(element.getPropertyAsString(AllureJMeter.SCENARIO_PATH));
    }

    @Override
    public void clearGui() {
        super.clearGui();
        path.setText("");
    }
}
